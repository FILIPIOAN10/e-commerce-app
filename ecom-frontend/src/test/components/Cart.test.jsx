import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import toast from 'react-hot-toast'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import Cart from '../../components/cart/Cart'
import { fakeServer, refuse } from '../fakeServer'
import { renderPage } from './checkoutHarness'

const lamp = { productId: 1, productName: 'Lamp', price: 50, specialPrice: 40, quantity: 2, cartItemId: 11 }
const mug = { productId: 2, productName: 'Mug', price: 10, specialPrice: null, quantity: 1, cartItemId: 12 }
const cartOf = (...products) => ({
  cartId: 5,
  products,
  totalPrice: products.reduce((sum, p) => sum + (p.specialPrice ?? p.price) * p.quantity, 0),
})

const openCart = ({ cart = [lamp, mug], cartId = 5, user = { id: 1 } } = {}) =>
  renderPage('/en/cart', <Cart />, '/en/cart', {
    auth: { user, address: [] },
    carts: { cart, cartId, totalPrice: 0 },
  })

const subtotal = () => screen.getByText('Subtotal').nextSibling.textContent
const row = (name) => screen.getByAltText(name).closest('.grid')

beforeEach(() => {
  vi.restoreAllMocks()
  vi.spyOn(toast, 'error')
  vi.spyOn(toast, 'success')
})

describe('Cart', () => {
  it('adds up what will be bought: the reduced prices, without what was saved for later', () => {
    fakeServer()
    openCart({ cart: [lamp, { ...mug, savedForLater: true }] })

    expect(subtotal()).toBe('$80.00')
    expect(screen.getByText('Saved for later')).toBeInTheDocument()
  })

  it('sends a cart the server has not seen, once', async () => {
    const requests = fakeServer({ 'POST /cart/create': {}, 'GET /carts/users/cart': cartOf(lamp) })
    const { store } = openCart({ cart: [{ ...lamp, cartItemId: undefined }], cartId: null })

    await waitFor(() => expect(store.getState().carts.cartId).toBe(5))
    expect(requests.sent('POST /cart/create').map((r) => r.body)).toEqual([[{ productId: 1, quantity: 2 }]])
  })

  it('does not insist when the server refuses the cart', async () => {
    const requests = fakeServer({ 'POST /cart/create': refuse(400, 'Lamp is sold out') })
    openCart({ cart: [{ ...lamp, cartItemId: undefined }], cartId: null })

    await waitFor(() => expect(requests.sent('POST /cart/create')).toHaveLength(1))
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(requests.sent('POST /cart/create')).toHaveLength(1)
  })

  it('takes the new quantity from the server', async () => {
    fakeServer({ 'PUT /cart/products/1/quantity/plus': cartOf({ ...lamp, quantity: 3 }, mug) })
    openCart()

    await userEvent.click(within(row('Lamp')).getByRole('button', { name: 'Increase quantity' }))

    await waitFor(() => expect(subtotal()).toBe('$130.00'))
    await waitFor(() => expect(JSON.parse(localStorage.getItem('cartItems'))[0].quantity).toBe(3))
  })

  it('puts the old quantity back when there is not enough stock', async () => {
    fakeServer({ 'PUT /cart/products/1/quantity/plus': refuse(400, 'Only 2 left') })
    openCart()

    await userEvent.click(within(row('Lamp')).getByRole('button', { name: 'Increase quantity' }))

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('Only 2 left'))
    expect(subtotal()).toBe('$90.00')
  })

  it('sends the whole cart again when the server has a different one, without adding twice', async () => {
    const requests = fakeServer({
      'PUT /cart/products/1/quantity/plus': refuse(404, 'Cart not found'),
      'POST /cart/create': {},
      'GET /carts/users/cart': cartOf({ ...lamp, quantity: 3 }, mug),
    })
    openCart()

    await userEvent.click(within(row('Lamp')).getByRole('button', { name: 'Increase quantity' }))

    await waitFor(() => expect(toast.success).toHaveBeenCalledWith('Quantity increased'))
    expect(requests.sent('POST /cart/create')[0].body[0]).toEqual({ productId: 1, quantity: 3 })
    expect(requests.sent('PUT')).toHaveLength(1)
  })

  it('removes a product, and brings it back if the server did not', async () => {
    fakeServer({ 'DELETE /carts/5/product/2': {}, 'DELETE /carts/5/product/1': refuse(500, 'Try later') })
    openCart()

    await userEvent.click(within(row('Mug')).getByTestId('remove-item-button'))
    await waitFor(() => expect(toast.success).toHaveBeenCalledWith('Mug removed from cart'))
    expect(screen.queryByAltText('Mug')).not.toBeInTheDocument()

    await userEvent.click(within(row('Lamp')).getByTestId('remove-item-button'))
    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('Try later'))
    expect(screen.getByAltText('Lamp')).toBeInTheDocument()
  })

  it('saves a product for later', async () => {
    fakeServer({ 'PUT /cart/items/12/save-for-later': cartOf(lamp, { ...mug, savedForLater: true }) })
    openCart()

    await userEvent.click(within(row('Mug')).getByRole('button', { name: 'Save for later' }))

    expect(await within(row('Mug')).findByRole('button', { name: 'Move to cart' })).toBeInTheDocument()
    expect(subtotal()).toBe('$80.00')
  })

  it('lets a visitor change a cart that only the browser has', async () => {
    const requests = fakeServer()
    openCart({ user: null, cartId: null, cart: [{ ...lamp, cartItemId: undefined }] })

    await userEvent.click(within(row('Lamp')).getByRole('button', { name: 'Decrease quantity' }))

    await waitFor(() => expect(subtotal()).toBe('$40.00'))
    expect(requests).toHaveLength(0)
  })
})
