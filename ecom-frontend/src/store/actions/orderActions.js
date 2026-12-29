import toast from "react-hot-toast";
import api from "../../api/api";
import { langPath } from "../../utils/languagePath";
import { errorMessage } from "../../utils/errorMessage";
import { completeCheckout, readPendingCheckout } from "../../utils/pendingCheckout";
import { removeKey } from "../../utils/safeStorage";
import { apiSlice } from "../api/apiSlice";

// Mutations stay as thunks for now, but they refresh the list by
// invalidating the RTK Query cache rather than re-dispatching a read
// thunk. That keeps one owner of request status and lets the read
// thunks be deleted.

// Key a checkout attempt so a double-click or a retried request creates one
// order, not two. Only for cash on delivery: a Stripe order is keyed by its
// PaymentIntent id.
const checkoutIdempotencyKey = () =>
    (typeof crypto !== "undefined" && crypto.randomUUID
        ? crypto.randomUUID()
        : `co-${Date.now()}-${Math.random().toString(36).slice(2)}`);

export const updateOrderStatusFromDashboard =
    (orderId, orderStatus, toast, setLoader, isAdmin) => async (dispatch, getState) => {
    try {
        setLoader(true);
        const { user } = getState().auth;
        const adminRequest = isAdmin ?? Boolean(user?.roles?.includes("ROLE_ADMIN"));
        const endpoint = adminRequest ? "/admin/orders/" : "/seller/orders/";

        const { data } = await api.put(`${endpoint}${orderId}/status`, { status: orderStatus });

        toast.success(data.message || "Order updated successfully");
        dispatch(apiSlice.util.invalidateTags(["Order"]));
    } catch (error) {
        toast.error(error?.response?.data?.message || "Internal Server Error");
    } finally {
        setLoader(false);
    }
};

export const getFilteredOrdersList = () => async (dispatch) => {
    try {
        dispatch({ type: "IS_FETCHING" });
        const { data } = await api.get("/orders/list");
        dispatch({
            type: "FETCH_FILTERED_ORDERS",
            payload: data,
        });
        dispatch({ type: "IS_SUCCESS" });
        return data;
    } catch (error) {
        dispatch({
            type: "IS_ERROR",
            payload: error?.response?.data?.message || "Failed to fetch orders",
        });
    }
};

let lastPreview = 0;

export const previewOrder = (addressId) => async (dispatch, getState) => {
    const thisPreview = ++lastPreview;
    const { appliedCoupons } = getState().coupon;
    // Answers can come back in another order, or after a coupon was added. An old
    // one would take that coupon off and show, then charge, the full price.
    const outdated = () => thisPreview !== lastPreview || getState().coupon.appliedCoupons !== appliedCoupons;
    try {
        const { data } = await api.post("/order/preview", { addressId, couponCodes: appliedCoupons });
        if (outdated()) return;
        dispatch({ type: "orderSummarySuccess", payload: data });
    } catch (error) {
        if (outdated()) return;
        toast.error(error?.response?.data?.message || "Failed to preview order");
    }
};

export const estimateShipping = (addressId, cartTotal) => async (dispatch) => {
    try {
        const { data } = await api.get(`/order/shipping/${addressId}?cartTotal=${cartTotal}`);
        dispatch({ type: "orderSummarySuccess", payload: { shippingCost: data, discountAmount: 0, totalAmount: 0, appliedCoupons: [] } });
    } catch {
        // silent
    }
};

export const placeGuestOrder = (payload, setLoading, navigate, toast) => async (dispatch) => {
    try {
        const { data } = await api.post("/public/orders/guest", payload, {
            headers: { "Idempotency-Key": checkoutIdempotencyKey() },
        });
        setLoading(false);
        toast.success(`Order placed: #${data.orderId}`);
        // The guest's cart lives in the browser: left there, it came back on the
        // next visit and could be ordered twice.
        removeKey("cartItems");
        dispatch({ type: "CLEAR_CART" });
        navigate(langPath("/track-order"), { state: { orderId: data.orderId, email: payload.email } });
    } catch (error) {
        setLoading(false);
        toast.error(errorMessage(error, "Failed to place guest order"));
    }
};

/** Opens a payment for the current cart: `{ clientSecret, amount, currency }`. */
export const createStripePayment = async (checkout) =>
    (await api.post("/order/stripe-client-secret", checkout)).data;

/**
 * 409 on a checkout POST does not mean the payment failed — it means this
 * exact Idempotency-Key is still being processed, and the server will replay
 * the original response once it lands. Treating it as a failure told a customer
 * whose order had just been accepted that their payment had not gone through.
 *
 * A repeat is normal: React runs effects twice in development, and in
 * production a double click or a network retry does the same. Send the same
 * key again and wait for the answer the first attempt is producing.
 */
const postWithIdempotencyRetry = async (url, payload, key, attempts = 4) => {
    for (let attempt = 0; ; attempt++) {
        try {
            return await api.post(url, payload, { headers: { "Idempotency-Key": key } });
        } catch (error) {
            const inFlight = error?.response?.status === 409;
            if (!inFlight || attempt >= attempts - 1) throw error;
            await new Promise((resolve) => setTimeout(resolve, 250 * 2 ** attempt));
        }
    }
};

/**
 * Turns a completed Stripe payment into an order, and returns it. Throws when
 * the server refuses: by then the customer may have paid, so the caller has to
 * say so instead of showing a success page. Safe to call again for the same
 * payment, because the payment id is also the idempotency key.
 */
export const confirmStripeOrder = (paymentIntentId) => async (dispatch, getState) => {
    const { auth, coupon } = getState();
    const pending = readPendingCheckout(paymentIntentId);
    const payload = {
        addressId: pending?.addressId ?? auth.selectedUserCheckoutAddress?.addressId,
        pgName: "Stripe",
        pgPaymentId: paymentIntentId,
        couponCodes: pending?.couponCodes ?? coupon.appliedCoupons ?? [],
    };
    const { data } = await postWithIdempotencyRetry("/order/users/payments/online", payload, paymentIntentId);

    completeCheckout({ paymentIntentId, orderId: data.orderId, totalAmount: data.totalAmount });
    removeKey("CHECKOUT_ADDRESS");
    removeKey("cartItems");
    dispatch({ type: "REMOVE_CHECKOUT_ADDRESS" });
    dispatch({ type: "CLEAR_CART" });
    dispatch({ type: "clearCoupon" });
    dispatch(apiSlice.util.invalidateTags(["Order"]));
    return data;
};
