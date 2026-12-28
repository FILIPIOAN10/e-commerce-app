import { describe, it, expect, vi, beforeEach } from 'vitest'
import { fireEvent, screen } from '@testing-library/react'

vi.mock('../../api/api', () => ({ default: { get: vi.fn(), post: vi.fn() } }))

import api from '../../api/api'
import PaymentConfirmation from '../../components/checkout/PaymentConfirmation'
import { savePendingCheckout } from '../../utils/pendingCheckout'
import { renderPage } from './checkoutHarness'

const back = (query) => renderPage('/en/checkout/order-confirm', <PaymentConfirmation />,
  `/en/checkout/order-confirm${query}`,
  // As after the page load on the way back from Stripe: no coupon in memory.
  { auth: { user: { email: 'ana@example.com' }, address: [], selectedUserCheckoutAddress: { addressId: 9 } } })
const PAID = '?payment_intent=pi_1&payment_intent_client_secret=pi_1_secret_a&redirect_status=succeeded'

describe('the page Stripe sends the customer back to', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.post.mockResolvedValue({ data: { orderId: 42, totalAmount: 56.93 } })
    savePendingCheckout({ paymentIntentId: 'pi_1', addressId: 5, couponCodes: ['SAVE10'] })
  })

  it('claims nothing until the server has answered', async () => {
    let answer
    api.post.mockReturnValue(new Promise((resolve) => { answer = resolve }))
    back(PAID)

    expect(screen.getByText('Confirming your order...')).toBeInTheDocument()
    expect(screen.queryByText('Order confirmed!')).not.toBeInTheDocument()

    answer({ data: { orderId: 42, totalAmount: 56.93 } })
    expect(await screen.findByText('Order confirmed!')).toBeInTheDocument()
    expect(screen.getByText(/\$56\.93 for order #42/)).toBeInTheDocument()
  })

  it('places the order with the coupons and address that were paid for', async () => {
    back(PAID)
    await screen.findByText('Order confirmed!')

    expect(api.post).toHaveBeenCalledTimes(1)
    const [url, body, config] = api.post.mock.calls[0]
    expect(url).toBe('/order/users/payments/online')
    expect(body).toEqual({ addressId: 5, pgName: 'Stripe', pgPaymentId: 'pi_1', couponCodes: ['SAVE10'] })
    expect(config.headers['Idempotency-Key']).toBe('pi_1')
  })

  it('shows the same order after a reload, without sending it again', async () => {
    const first = back(PAID)
    await screen.findByText('Order confirmed!')
    first.unmount()

    back(PAID)
    expect(screen.getByText(/order #42/)).toBeInTheDocument()
    expect(api.post).toHaveBeenCalledTimes(1)
  })

  it('says so when the money was taken but the order was refused, and can try again', async () => {
    api.post.mockRejectedValueOnce({ response: { status: 400, data: { message: 'Payment amount does not match order total' } } })
    back(PAID)

    expect(await screen.findByText('Your order is not registered yet')).toBeInTheDocument()
    expect(screen.getByRole('alert')).toHaveTextContent('Please do not pay again')
    expect(screen.getByText('Payment amount does not match order total')).toBeInTheDocument()
    expect(screen.getByText('pi_1')).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Check again' }))
    expect(await screen.findByText('Order confirmed!')).toBeInTheDocument()
    expect(api.post.mock.calls[1][1].couponCodes).toEqual(['SAVE10'])
  })

  it('does not claim a payment the bank is still working on', async () => {
    api.post.mockRejectedValue({ response: { status: 400, data: { message: 'Payment has not succeeded' } } })
    back('?payment_intent=pi_1&redirect_status=processing')

    expect(await screen.findByText('Your payment is not confirmed yet')).toBeInTheDocument()
    expect(screen.queryByText(/went through/)).not.toBeInTheDocument()
  })

  it('reports a declined payment, orders nothing and keeps the cart', () => {
    localStorage.setItem('cartItems', '[1]')
    back('?payment_intent=pi_1&redirect_status=failed')

    expect(screen.getByText('Payment failed')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Try another payment' })).toHaveAttribute('href', '/en/checkout')
    expect(api.post).not.toHaveBeenCalled()
    expect(localStorage.getItem('cartItems')).toBe('[1]')
  })

  it('confirms nothing when there is no payment', () => {
    back('')

    expect(screen.getByText('No payment to confirm')).toBeInTheDocument()
    expect(api.post).not.toHaveBeenCalled()
  })
})
