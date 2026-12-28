import { describe, it, expect, vi, beforeEach } from 'vitest'
import { act, fireEvent, screen, waitFor } from '@testing-library/react'

const stripe = { confirmPayment: vi.fn() }
const elements = { submit: vi.fn() }
vi.mock('@stripe/stripe-js', () => ({ loadStripe: () => Promise.resolve(null) }))
vi.mock('@stripe/react-stripe-js', () => ({
  Elements: ({ children }) => children,
  PaymentElement: () => <p>card form</p>,
  useStripe: () => stripe,
  useElements: () => elements,
}))
vi.mock('../../api/api', () => ({ default: { get: vi.fn(), post: vi.fn() } }))

import api from '../../api/api'
import StripePayment from '../../components/checkout/StripePayment'
import { readPendingCheckout } from '../../utils/pendingCheckout'
import { renderPage } from './checkoutHarness'

const address = { addressId: 5, city: 'Bucharest', country: 'Romania' }
const state = (over = {}) => ({
  auth: { user: { email: 'ana@example.com', username: 'ana' }, address: [], selectedUserCheckoutAddress: address },
  carts: { cart: [{ productId: 1, quantity: 1, specialPrice: 50 }], totalPrice: 50, cartId: 1 },
  coupon: { appliedCoupons: ['SAVE10'] },
  ...over,
})
const open = (preloaded = state()) => renderPage('/pay', <StripePayment />, '/pay', preloaded)

describe('the Stripe step', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.post.mockResolvedValue({ data: { clientSecret: 'pi_1_secret_a', amount: 56.93, currency: 'usd' } })
    elements.submit.mockResolvedValue({})
    stripe.confirmPayment.mockResolvedValue({})
  })

  it('names the amount that will be charged, not the cart total', async () => {
    open()

    expect(await screen.findByRole('button', { name: 'Pay $56.93' })).toBeInTheDocument()
    expect(api.post).toHaveBeenCalledWith('/order/stripe-client-secret',
      expect.objectContaining({ couponCodes: ['SAVE10'], address }))
  })

  it('opens a new payment when a coupon changes the price', async () => {
    const { store } = open()
    await screen.findByRole('button', { name: 'Pay $56.93' })

    api.post.mockResolvedValue({ data: { clientSecret: 'pi_2_secret_b', amount: 62.5 } })
    act(() => { store.dispatch({ type: 'clearCoupon' }) })

    expect(await screen.findByRole('button', { name: 'Pay $62.50' })).toBeInTheDocument()
    expect(screen.queryByText('Pay $56.93')).not.toBeInTheDocument()
  })

  it('opens a new payment each time the step is entered', async () => {
    open().unmount()
    open()

    await screen.findByRole('button', { name: 'Pay $56.93' })
    expect(api.post).toHaveBeenCalledTimes(2)
  })

  it('waits for the address instead of pricing the order without one', () => {
    open(state({ auth: { user: { email: 'ana@example.com' }, selectedUserCheckoutAddress: null } }))

    expect(api.post).not.toHaveBeenCalled()
  })

  it('remembers the coupons and the address before leaving for Stripe, and pays once', async () => {
    let answer
    stripe.confirmPayment.mockReturnValue(new Promise((resolve) => { answer = resolve }))
    open()
    const pay = await screen.findByRole('button', { name: 'Pay $56.93' })

    fireEvent.click(pay)
    fireEvent.click(pay)
    await waitFor(() => expect(stripe.confirmPayment).toHaveBeenCalled())

    expect(readPendingCheckout('pi_1')).toEqual({ paymentIntentId: 'pi_1', addressId: 5, couponCodes: ['SAVE10'] })
    expect(stripe.confirmPayment).toHaveBeenCalledTimes(1)

    await act(async () => { answer({ error: { message: 'Your card was declined.' } }) })
    expect(screen.getByText('Your card was declined.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Pay $56.93' })).toBeEnabled()
  })

  it('says why there is no card form, and can try again', async () => {
    api.post.mockRejectedValueOnce({ response: { data: { message: 'Cart is Empty' } } })
    open()

    expect(await screen.findByText('Cart is Empty')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await screen.findByRole('button', { name: 'Pay $56.93' })).toBeInTheDocument()
  })
})
