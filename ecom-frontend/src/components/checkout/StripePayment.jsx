import { Alert, Button, Skeleton } from '@mui/material'
import { Elements } from '@stripe/react-stripe-js';
import { loadStripe } from '@stripe/stripe-js';
import React, { useEffect, useMemo, useState } from 'react'
import { useSelector } from 'react-redux'
import PaymentForm from './PaymentForm';
import { createStripePayment } from '../../store/actions';
import { errorMessage } from '../../utils/errorMessage';
import { paymentIntentIdOf, savePendingCheckout } from '../../utils/pendingCheckout';

const stripePromise = loadStripe(import.meta.env.VITE_STRIPE_PUBLISHABLE_KEY);

const StripePayment = () => {
  const {user, selectedUserCheckoutAddress: address} = useSelector((state) => state.auth);
  const {appliedCoupons} = useSelector((state) => state.coupon);
  const [payment, setPayment] = useState(null);
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);

  // A new payment each time this step opens, or anything in the price changes.
  // Keeping the first one meant that going back to add a coupon still charged
  // the old amount, and the order was then refused for not matching it.
  useEffect(() => {
    if (!address?.addressId) return;
    let outdated = false;
    setPayment(null);
    setError("");
    createStripePayment({
      email: user.email,
      name: user.username,
      address,
      description: `Order for ${user.email}`,
      couponCodes: appliedCoupons,
    })
      .then((data) => { if (!outdated) setPayment(data); })
      .catch((e) => { if (!outdated) setError(errorMessage(e, "We could not prepare the payment.")); });
    return () => { outdated = true; };
  }, [address, appliedCoupons, user, attempt]);

  // Memoize options object to prevent Elements remounting
  const options = useMemo(() => ({ clientSecret: payment?.clientSecret }), [payment]);

  if (error) {
    return (
      <div className='max-w-lg mx-auto p-4'>
        <Alert severity='error' action={<Button color='inherit' size='small' onClick={() => setAttempt((n) => n + 1)}>Try again</Button>}>
          {error}
        </Alert>
      </div>
    )
  }
  if (!payment) {
    return (
      <div className='max-w-lg mx-auto'>
        <Skeleton/>
      </div>
    )
  }
  return (
    <Elements key={payment.clientSecret} stripe={stripePromise} options={options}>
      <PaymentForm
        clientSecret={payment.clientSecret}
        amount={payment.amount}
        beforeConfirm={() => savePendingCheckout({
          paymentIntentId: paymentIntentIdOf(payment.clientSecret),
          addressId: address.addressId,
          couponCodes: appliedCoupons,
        })}
      />
    </Elements>
  )
}

export default StripePayment
