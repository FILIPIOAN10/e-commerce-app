import { describe, it, expect, vi, beforeEach } from 'vitest'
import { fireEvent, screen, waitFor } from '@testing-library/react'

vi.mock('../../api/api', () => ({ default: { get: vi.fn(), post: vi.fn() } }))
vi.mock('../../components/checkout/StripePayment', () => ({ default: () => <p>card form</p> }))

import api from '../../api/api'
import Checkout from '../../components/checkout/Checkout'
import { renderPage } from './checkoutHarness'

const lamp = { productId: 1, productName: 'Lamp', quantity: 2, specialPrice: 20 }
const address = { addressId: 5, buildingName: 'Building 1', city: 'Bucharest', country: 'Romania' }
// After a page load: the lines are back from localStorage, the cart id is not.
const reloaded = { carts: { cart: [lamp], totalPrice: 40, cartId: null } }
const open = (state = reloaded) => renderPage('/en/checkout', <Checkout />, '/en/checkout', state)

describe('checkout after a page load', () => {
  let answers
  beforeEach(() => {
    vi.clearAllMocks()
    sessionStorage.setItem('checkoutProgress', JSON.stringify({
      activeStep: 2, selectedUserCheckoutAddress: address, paymentMethod: 'Stripe', appliedCoupons: ['SAVE10'],
    }))
    answers = {
      '/cart/create': async () => ({ data: 'Cart created/updated with the new items successfully' }),
      '/order/preview': async () => ({
        data: { discountAmount: 4, shippingCost: 0, taxAmount: 6.84, totalAmount: 42.84, appliedCoupons: ['SAVE10'] },
      }),
    }
    api.post.mockImplementation((url) => answers[url]())
    api.get.mockImplementation(async (url) => ({
      data: url === '/users/addresses' ? [address] : { cartId: 3, products: [{ ...lamp, cartItemId: 9 }], totalPrice: 40 },
    }))
  })

  it('gives the server the cart on screen before anything is priced, and keeps showing it', async () => {
    const { store } = open()

    expect(await screen.findByText('$42.84')).toBeInTheDocument()
    expect(screen.getByText('$40.00')).toBeInTheDocument()
    expect(screen.queryByText(/NaN/)).not.toBeInTheDocument()
    expect(store.getState().carts.cartId).toBe(3)

    const calls = api.post.mock.calls
    expect(calls[0]).toEqual(['/cart/create', [{ productId: 1, quantity: 2 }]])
    expect(calls.filter(([url]) => url === '/cart/create')).toHaveLength(1)
    expect(calls.find(([url]) => url === '/order/preview')[1]).toEqual({ addressId: 5, couponCodes: ['SAVE10'] })
  })

  it('does not go on with another cart when the server refuses this one', async () => {
    answers['/cart/create'] = () => Promise.reject({ response: { data: { message: 'Lamp is not available' } } })
    open()

    expect(await screen.findByText(/Lamp is not available/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Review your cart' })).toHaveAttribute('href', '/en/cart')
    expect(screen.getByRole('button', { name: 'Proceed' })).toBeDisabled()
    expect(api.post.mock.calls.map(([url]) => url)).toEqual(['/cart/create'])
  })

  it('leaves a cart the server already has alone, and saves the coupons with the progress', async () => {
    open({ carts: { cart: [lamp], totalPrice: 40, cartId: 3 } })
    await screen.findByText('$42.84')
    fireEvent.click(screen.getByRole('button', { name: 'Proceed' }))

    expect(await screen.findByText('card form')).toBeInTheDocument()
    expect(api.post.mock.calls.some(([url]) => url === '/cart/create')).toBe(false)
    await waitFor(() => expect(JSON.parse(sessionStorage.getItem('checkoutProgress')))
      .toMatchObject({ activeStep: 3, appliedCoupons: ['SAVE10'] }))
  })
})
