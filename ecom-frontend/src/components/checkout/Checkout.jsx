import { Alert, Button, Step, StepLabel, Stepper } from '@mui/material';
import React, { useEffect, useRef, useState } from 'react'
import AddressInfo from './AddressInfo';
import { useDispatch, useSelector } from 'react-redux';
import { addPaymentMethod, getUserAddresses, selectedUserCheckoutAddress as setCheckoutAddress, syncServerCart } from '../../store/actions';
import toast from 'react-hot-toast';
import LangLink from '../shared/LangLink';
import Skeleton from '../shared/Skeleton';
import ErrorPage from '../shared/ErrorPage';
import PaymentMethod from './PaymentMethod';
import OrderSummary from './OrderSummary';
import StripePayment from './StripePayment';
import PaypalPayment from './PaypalPayment';

const CHECKOUT_PROGRESS_KEY = "checkoutProgress";

const loadSavedProgress = () => {
  try {
    const saved = sessionStorage.getItem(CHECKOUT_PROGRESS_KEY);
    return saved ? JSON.parse(saved) : null;
  } catch {
    return null;
  }
};

const saveProgress = (progress) => {
  try {
    sessionStorage.setItem(CHECKOUT_PROGRESS_KEY, JSON.stringify(progress));
  } catch {
    // ignore storage errors
  }
};

const Checkout = () => {

    const [activeStep,setActiveStep] = useState(() => loadSavedProgress()?.activeStep ?? 0);
    const {isLoading ,errorMessage} = useSelector((state)=> state.errors);
    const {cart ,totalPrice, cartId} = useSelector((state)=> state.carts);
    const dispatch = useDispatch();

    const {address,selectedUserCheckoutAddress} = useSelector(
      (state) => state.auth
    );

    const {paymentMethod} = useSelector((state) => state.payment);
    const {appliedCoupons} = useSelector((state) => state.coupon);
    const [restored, setRestored] = useState(false);
    const [cartSynced, setCartSynced] = useState(Boolean(cartId) || !cart?.length);
    const [cartError, setCartError] = useState("");
    // Prices come from the server's cart and its coupons, so no step is shown
    // before both are what the customer last saw.
    const ready = restored && cartSynced;

    // Without a cartId this cart was read from the browser (a reload, a login),
    // and the server may hold another one. Once: React mounts effects twice in
    // development, and two pushes at the same time collide.
    const syncStarted = useRef(false);
    useEffect(() => {
      if (cartSynced || syncStarted.current) return;
      syncStarted.current = true;
      dispatch(syncServerCart(setCartError)).then(() => setCartSynced(true));
    }, [cartSynced, dispatch]);

    // Restore selections from sessionStorage on mount
    useEffect(() => {
      const saved = loadSavedProgress();
      if (saved?.selectedUserCheckoutAddress) {
        dispatch(setCheckoutAddress(saved.selectedUserCheckoutAddress));
      }
      if (saved?.paymentMethod) {
        dispatch(addPaymentMethod(saved.paymentMethod));
      }
      if (saved?.appliedCoupons?.length) {
        dispatch({ type: "couponsRestored", payload: saved.appliedCoupons });
      }
      setRestored(true);
    }, [dispatch]);

    // Persist progress whenever it changes
    useEffect(() => {
      if (!restored) return;
      saveProgress({
        activeStep,
        selectedUserCheckoutAddress,
        paymentMethod,
        appliedCoupons,
      });
    }, [restored, activeStep, selectedUserCheckoutAddress, paymentMethod, appliedCoupons]);

    const handleBack = () =>{
      setActiveStep((prevStep) => prevStep -1);
    }

        const handleNext = () =>{
          if(activeStep === 0 && !selectedUserCheckoutAddress) {
            toast.error("Please select checkout address before proceeding.");
            return;
          }
          if(activeStep ===1 && (!selectedUserCheckoutAddress || !paymentMethod)) {
            toast.error("Please select payment method before proceeding.");
            return;
          }
          
      setActiveStep((prevStep) => prevStep +1);
    }
    const steps = [
        "Address",
        "Payment Method",
        "Order Summary",
        "Payment",
    ];
    useEffect(() => {
      dispatch(getUserAddresses());
    },[dispatch]);
  return (
    <div className='py-14 min-h-[calc(100vh-100px)]'>
      <Stepper activeStep={activeStep} alternativeLabel>
        {steps.map((label,index) => (
            <Step key={index}>
                <StepLabel>
                    {label}
                </StepLabel>
            </Step>
        ))}
      </Stepper>

        {cartError ? (
          <Alert severity='error' className='max-w-lg mx-auto mt-8'>
            {cartError} <LangLink className='underline' to='/cart'>Review your cart</LangLink>
          </Alert>
        ) : isLoading || !ready ? (
          <div className='lg:w-[80%] mx-auto py-5'> 
            <Skeleton/>
          </div>
        ) : (
        <div className='mt-5'>
           {activeStep === 0 && <AddressInfo address={address}/>}
           {activeStep === 1 && <PaymentMethod />}
            {activeStep === 2 && <OrderSummary
                                  totalPrice={totalPrice}
                                  cart={cart}
                                  address={selectedUserCheckoutAddress}
                                  paymentMethod={paymentMethod}  />}
        {activeStep === 3 &&
        
        <>
          {paymentMethod === "Stripe" ? (
            <StripePayment/>
          ) : (
            <PaypalPayment/>
          )}
          </>}
                              
        </div>
        )}


      <div
        className='flex justify-between items-center px-4 fixed z-50 h-24 bottom-0 bg-white dark:bg-gray-800 left-0 w-full py-4 border-slate-200 dark:border-gray-700'
        style={{boxShadow:"0 -2px 4px rgba(100,100,100,0.15)"}}
        >
      <Button
        variant='outlined'
        disabled={activeStep ===0}
        onClick={handleBack}>
        Back
      </Button>
      {activeStep !== steps.length - 1  && (
        <button
        disabled ={
            errorMessage || cartError || !ready || (
              (activeStep === 0 ? !selectedUserCheckoutAddress 
                : activeStep === 1  ? !paymentMethod : false)
            )
        }
          className={`bg-custom-blue font-semibold px-6 h-10 rounded-md text-white
            ${
              errorMessage || cartError || !ready ||
              ( activeStep === 0 && !selectedUserCheckoutAddress ) || 
              (activeStep === 1  && !paymentMethod)
              ? "opacity-60"
              : ""
            }`}
           onClick={handleNext}>
          Proceed
        </button>
      )}
      </div>
      {errorMessage && <ErrorPage message={errorMessage}/>}
    </div>
  )
}

export default Checkout;
