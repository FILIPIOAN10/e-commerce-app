import { readJson, removeKey, writeJson } from "./safeStorage";

/**
 * What an order is made of, kept across the trip to Stripe. The page is loaded
 * again on the way back, and whatever lived only in memory is gone: an order
 * sent without its coupon is priced higher than what was just paid, and refused.
 *
 * localStorage, because a bank's own app may bring the customer back in a new tab.
 */
const PENDING = "pendingCheckout";
const COMPLETED = "completedCheckout";

/** "pi_123_secret_456" -> "pi_123" */
export const paymentIntentIdOf = (clientSecret) => String(clientSecret).split("_secret")[0];

export const savePendingCheckout = (checkout) => writeJson(PENDING, checkout);

export const readPendingCheckout = (paymentIntentId) => {
    const saved = readJson(PENDING);
    return saved?.paymentIntentId === paymentIntentId ? saved : null;
};

/** Remembered so that reloading the confirmation page shows the same order. */
export const completeCheckout = (order) => {
    removeKey(PENDING);
    writeJson(COMPLETED, order);
};

export const readCompletedCheckout = (paymentIntentId) => {
    const saved = readJson(COMPLETED);
    return paymentIntentId && saved?.paymentIntentId === paymentIntentId ? saved : null;
};
