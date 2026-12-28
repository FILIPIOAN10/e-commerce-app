import { Button, CircularProgress } from '@mui/material';
import React, { useCallback, useEffect, useRef, useState } from 'react'
import { FaCheckCircle, FaExclamationTriangle, FaTimesCircle } from 'react-icons/fa';
import { useDispatch } from 'react-redux';
import { useLocation } from 'react-router-dom'
import { confirmStripeOrder } from '../../store/actions';
import { errorMessage } from '../../utils/errorMessage';
import { formatPrice } from '../../utils/formatPrice';
import { readCompletedCheckout } from '../../utils/pendingCheckout';
import LangLink from '../shared/LangLink';

const Panel = ({ icon, title, children }) => (
    <div className='min-h-screen flex items-center justify-center dark:bg-gray-950'>
        <div className="p-8 rounded-lg shadow-lg text-center max-w-md mx-auto border border-gray-200 dark:border-gray-700 dark:bg-gray-800 dark:text-white">
            <div className="mb-4 flex justify-center">{icon}</div>
            <h2 className='text-3xl font-bold text-gray-800 dark:text-white mb-2'>{title}</h2>
            <div className="dark:text-gray-300 space-y-4">{children}</div>
        </div>
    </div>
)

/**
 * Where Stripe sends the customer back to. Coming back is not the same as having
 * paid, and having paid is not the same as having an order, so this page only
 * says "confirmed" once the server has answered with one.
 */
const PaymentConfirmation = () => {
    const searchParams = new URLSearchParams(useLocation().search);
    const paymentIntent = searchParams.get("payment_intent");
    const redirectStatus = searchParams.get("redirect_status");
    const dispatch = useDispatch();

    const [order, setOrder] = useState(() => readCompletedCheckout(paymentIntent));
    const [error, setError] = useState("");
    const declined = redirectStatus === "failed";

    const confirm = useCallback(async () => {
        setError("");
        try {
            setOrder(await dispatch(confirmStripeOrder(paymentIntent)));
            sessionStorage.removeItem("checkoutProgress");
        } catch (e) {
            setError(errorMessage(e, "The shop did not answer."));
        }
    }, [dispatch, paymentIntent]);

    // One confirmation per payment intent: React mounts effects twice in
    // development, and both runs would post the same order.
    const confirmedIntent = useRef(null);
    useEffect(() => {
        if (!paymentIntent || declined || order || confirmedIntent.current === paymentIntent) return;
        confirmedIntent.current = paymentIntent;
        confirm();
    }, [paymentIntent, declined, order, confirm]);

    if (order) {
        return (
            <Panel icon={<FaCheckCircle size={64} className="text-green-500"/>} title="Order confirmed!">
                <p>Thank you for your purchase! We received your payment of {formatPrice(order.totalAmount)} for order #{order.orderId}.</p>
                <LangLink className="text-blue-600 dark:text-blue-400 underline" to={`/track-order?order=${order.orderId}`}>Track your order</LangLink>
            </Panel>
        )
    }
    if (!paymentIntent) {
        return (
            <Panel icon={<FaExclamationTriangle size={64} className="text-amber-500"/>} title="No payment to confirm">
                <LangLink className="text-blue-600 dark:text-blue-400 underline" to="/cart">Back to your cart</LangLink>
            </Panel>
        )
    }
    if (declined) {
        return (
            <Panel icon={<FaTimesCircle size={64} className="text-red-500"/>} title="Payment failed">
                <p>The payment did not go through and no order was placed. Your cart is still saved.</p>
                <LangLink className="text-blue-600 dark:text-blue-400 underline" to="/checkout">Try another payment</LangLink>
            </Panel>
        )
    }
    if (error) {
        return (
            <Panel icon={<FaExclamationTriangle size={64} className="text-amber-500"/>}
                   title={redirectStatus === "succeeded" ? "Your order is not registered yet" : "Your payment is not confirmed yet"}>
                <p role="alert">
                    {redirectStatus === "succeeded"
                        ? "Your payment went through, but we could not register the order. Please do not pay again."
                        : "Your bank has not confirmed the payment yet. Please do not pay again; check back in a few minutes."}
                </p>
                <p className="text-sm">{error}</p>
                <Button variant="contained" onClick={confirm}>Check again</Button>
                <p className="text-sm">
                    If this does not change, <LangLink className="underline" to="/contact">contact us</LangLink> with
                    this payment reference: <strong className="break-all">{paymentIntent}</strong>
                </p>
            </Panel>
        )
    }
    return (
        <Panel icon={<CircularProgress size={64}/>} title="Confirming your order...">
            <p>Please keep this page open.</p>
        </Panel>
    )
}

export default PaymentConfirmation
