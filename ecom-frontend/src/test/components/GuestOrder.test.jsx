import { describe, it, expect, vi, beforeEach } from 'vitest'
import { fireEvent, screen, waitFor } from '@testing-library/react'
import { useLocation } from 'react-router-dom'

vi.mock('../../api/api', () => ({ default: { get: vi.fn(), post: vi.fn() } }))
vi.mock('../../components/shared/OrderTrackingModal', () => ({
  default: ({ open }) => (open ? <p>tracking dialog</p> : null),
}))

import api from '../../api/api'
import GuestCheckout from '../../components/checkout/GuestCheckout'
import TrackOrder from '../../components/track/TrackOrder'
import { renderPage } from './checkoutHarness'

const carts = {
  cart: [
    { productId: 1, productName: 'Lamp', quantity: 2, specialPrice: 20 },
    { productId: 2, productName: 'Chair', quantity: 1, specialPrice: 90, savedForLater: true },
  ],
}
const PREVIEW = '/public/orders/guest/preview'
const previews = () => api.post.mock.calls.filter(([url]) => url === PREVIEW)
const type = (placeholder, value) => fireEvent.change(screen.getByPlaceholderText(placeholder), { target: { value } })

describe('guest checkout', () => {
  let answers
  beforeEach(() => {
    vi.clearAllMocks()
    answers = {
      [PREVIEW]: () => Promise.resolve({ data: { subtotal: 40, shippingCost: 3, taxAmount: 8.17, totalAmount: 51.17 } }),
      '/public/orders/guest': () => Promise.resolve({ data: { orderId: 77 } }),
    }
    api.post.mockImplementation((url) => answers[url]())
  })
  const Where = () => {
    const { pathname, state } = useLocation()
    return <p data-testid="where">{pathname} {JSON.stringify(state)}</p>
  }
  const open = () => renderPage('/*', <><GuestCheckout /><Where /></>, '/en/guest-checkout', { carts })

  it('shows the total with shipping and VAT, for the items being bought now', async () => {
    open()
    expect(screen.getByRole('button', { name: 'Place Order' })).toBeDisabled()

    expect(await screen.findByTestId('guest-total')).toHaveTextContent('$51.17')
    expect(screen.getByText('$3.00')).toBeInTheDocument()
    expect(screen.getByText('$8.17')).toBeInTheDocument()
    expect(screen.queryByText(/Chair/)).not.toBeInTheDocument()
    expect(previews()).toEqual([[PREVIEW, { country: 'Romania', items: [{ productId: 1, quantity: 2 }] }]])
    expect(screen.getByRole('button', { name: 'Place Order' })).toBeEnabled()
  })

  it('asks again when the country changes, and never shows the old total meanwhile', async () => {
    open()
    await screen.findByTestId('guest-total')

    answers[PREVIEW] = () => Promise.resolve({ data: { subtotal: 40, shippingCost: 5, taxAmount: 0, totalAmount: 45 } })
    type('Country', 'Germany')
    expect(screen.queryByTestId('guest-total')).not.toBeInTheDocument()

    await waitFor(() => expect(screen.getByTestId('guest-total')).toHaveTextContent('$45.00'))
    expect(previews().at(-1)[1].country).toBe('Germany')
  })

  it('says why there is no total, and does not take the order', async () => {
    answers[PREVIEW] = () => Promise.reject({ response: { data: { message: 'Insufficient stock for product: Lamp' } } })
    open()

    expect(await screen.findByRole('alert')).toHaveTextContent('Insufficient stock for product: Lamp')
    expect(screen.getByRole('button', { name: 'Place Order' })).toBeDisabled()
  })

  it('places the order, empties the saved cart and opens the tracking page for it', async () => {
    localStorage.setItem('cartItems', JSON.stringify(carts.cart))
    open()
    await screen.findByTestId('guest-total')
    type('Email', 'ana@example.com')
    type('Building Name', 'Building 1')
    type('Street', 'Main Street 1')
    type('City', 'Bucharest')
    type('State', 'Bucharest')
    type('Pincode', '010101')
    fireEvent.click(screen.getByRole('button', { name: 'Place Order' }))

    await waitFor(() => expect(screen.getByTestId('where')).toHaveTextContent('/en/track-order'))
    expect(screen.getByTestId('where')).toHaveTextContent('{"orderId":77,"email":"ana@example.com"}')
    expect(localStorage.getItem('cartItems')).toBeNull()

    const [, body] = api.post.mock.calls.find(([url]) => url === '/public/orders/guest')
    expect(body.items).toEqual([{ productId: 1, quantity: 2 }])
    expect(body.address).not.toHaveProperty('email')
  })
})

describe('order tracking', () => {
  const order = { orderId: 77, orderStatus: 'Packed', orderDate: '2026-12-28', items: [], shippingCost: 3, totalAmount: 51.17 }
  beforeEach(() => {
    vi.clearAllMocks()
    api.post.mockResolvedValue({ data: order })
    api.get.mockResolvedValue({ data: order })
  })
  const open = (entry, user = null) => renderPage('/en/track-order', <TrackOrder />, entry,
    { auth: { user, address: [], selectedUserCheckoutAddress: null } })

  it('lets a guest find an order by its number and email', async () => {
    open('/en/track-order?order=77')
    expect(screen.getByPlaceholderText(/Enter Order ID/)).toHaveValue('77')
    expect(api.post).not.toHaveBeenCalled()

    fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'ana@example.com' } })
    fireEvent.click(screen.getByRole('button', { name: 'Track' }))

    expect(await screen.findByText('Order #77')).toBeInTheDocument()
    expect(api.post).toHaveBeenCalledWith('/public/orders/track', { orderId: 77, email: 'ana@example.com' })
    // The dialog and the account address both need a login.
    expect(api.get).not.toHaveBeenCalled()
    expect(screen.queryByText('tracking dialog')).not.toBeInTheDocument()
  })

  it('shows the order that was just placed', async () => {
    open({ pathname: '/en/track-order', state: { orderId: 77, email: 'ana@example.com' } })

    expect(await screen.findByText(/Order #77 is placed/)).toBeInTheDocument()
    expect(api.post).toHaveBeenCalledWith('/public/orders/track', { orderId: 77, email: 'ana@example.com' })
  })

  it('opens the link from an email for a signed-in customer', async () => {
    open('/en/track-order?order=77', { username: 'ana' })

    expect(await screen.findByText('Order #77')).toBeInTheDocument()
    expect(api.get).toHaveBeenCalledWith('/orders/track/77')
    expect(screen.queryByLabelText('Email')).not.toBeInTheDocument()
  })

  it('does not send something that is not an order number', async () => {
    open('/en/track-order', { username: 'ana' })
    fireEvent.change(screen.getByPlaceholderText(/Enter Order ID/), { target: { value: '../admin' } })
    fireEvent.click(screen.getByRole('button', { name: 'Track' }))

    expect(await screen.findByText('Enter a valid order number')).toBeInTheDocument()
    expect(api.get).not.toHaveBeenCalled()
  })
})
