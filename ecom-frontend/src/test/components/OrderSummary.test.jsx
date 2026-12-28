import { describe, it, expect, vi, beforeEach } from 'vitest'
import { act, screen } from '@testing-library/react'

vi.mock('../../api/api', () => ({ default: { get: vi.fn(), post: vi.fn() } }))

import api from '../../api/api'
import OrderSummary from '../../components/checkout/OrderSummary'
import { renderPage } from './checkoutHarness'

// Every answer carries its own list of coupons. Taken as a change, it asked for
// the next preview, and the page kept calling the server for as long as it was open.
describe('the order summary step', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    // Not instant, like a real server: an instant answer would hang the test
    // instead of failing it.
    api.post.mockImplementation(async (url, { couponCodes }) => {
      await new Promise((resolve) => setTimeout(resolve, 5))
      return { data: { discountAmount: 5, shippingCost: 3, taxAmount: 0, totalAmount: 48, appliedCoupons: [...couponCodes] } }
    })
  })

  it('prices the order once, and again only when the coupons change', async () => {
    const address = { addressId: 5 }
    const { store } = renderPage('/pay',
      <OrderSummary totalPrice={50} cart={[]} address={address} paymentMethod="Stripe" />, '/pay',
      { coupon: { appliedCoupons: ['SAVE10'] } })
    const settle = () => act(() => new Promise((resolve) => setTimeout(resolve, 100)))

    await settle()
    expect(screen.getByText('$48.00')).toBeInTheDocument()
    expect(api.post).toHaveBeenCalledTimes(1)

    act(() => { store.dispatch({ type: 'clearCoupon' }) })
    await settle()
    expect(api.post).toHaveBeenCalledTimes(2)
    expect(api.post.mock.calls[1][1].couponCodes).toEqual([])
  })
})
