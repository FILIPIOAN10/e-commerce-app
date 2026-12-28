import { Skeleton } from '@mui/material';
import { PaymentElement, useElements, useStripe } from '@stripe/react-stripe-js'
import React, { useState } from 'react'
import { formatPrice } from '../../utils/formatPrice';
import { langPath } from '../../utils/languagePath';

/** `amount` is what Stripe will charge, never the cart total. */
const PaymentForm = ({clientSecret, amount, beforeConfirm}) => {

    const stripe = useStripe();
    const elements = useElements();
    const [errorMessage,setErrorMessage] = useState("");
    const [submitting,setSubmitting] = useState(false);
    
    const handleSubmit = async (e) => {
        e.preventDefault();
        if(!stripe || !elements || submitting){
            return;
        }
        setSubmitting(true);
        setErrorMessage("");

        // checking form for errors
        const {error: submitError} = await elements.submit();
        
        if(submitError) {
            setErrorMessage(submitError.message);
            setSubmitting(false);
            return;
        }
        
        beforeConfirm();

        // confirm the payment with stripe
        const {error} = await stripe.confirmPayment({
            elements,
            clientSecret,
            confirmParams: {
                return_url: `${window.location.origin}${langPath("/checkout/order-confirm")}`,
            },
        });
        
        if(error){
            setErrorMessage(error.message);
            setSubmitting(false);
        }
    };
    
    const paymentElementOptions= {
        layout: "tabs",
    }

    const isLoading = !clientSecret || !stripe || !elements;

  return (
    <form onSubmit={handleSubmit} className='max-w-lg mx-auto p-4'>
        <h2 className='text-xl font-semibold mb-4'>Payment Information</h2>
        {isLoading ? (

            <Skeleton />

        ) : ( 
        <>
        {clientSecret && <PaymentElement options={paymentElementOptions}/>}
        {errorMessage && (
            <div className='text-red-500 mt-2'>{errorMessage}</div>
        )}
        <button
          className='text-white w-full px-5 py-[10px] bg-black mt-2 rounded-md font-bold disabled:opacity-50 disabled:animate-pulse'
            disabled={submitting}>
            {submitting ? "Processing..." : `Pay ${formatPrice(amount)}`}
            </button>        
        </>)}
    </form>
  )
}

export default PaymentForm
