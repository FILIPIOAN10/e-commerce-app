import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import toast from 'react-hot-toast'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeServer, refuse } from '../fakeServer'

vi.mock('../../components/shared/ReviewsSection', () => ({ default: () => <p>the reviews</p> }))
vi.mock('../../components/shared/QuestionsSection', () => ({ default: () => <p>the questions</p> }))
vi.mock('../../components/shared/SimilarProducts', () => ({ default: () => null }))
vi.mock('../../components/shared/FrequentlyBoughtTogether', () => ({ default: () => null }))

import ProductDetail from '../../components/products/ProductDetail'
import ProductCard from '../../components/shared/ProductCard'
import { renderPage } from './checkoutHarness'

const lamp = {
  productId: 1, productName: 'Lamp', description: 'A lamp for the desk', categoryName: 'Home',
  price: 50, specialPrice: 40, discount: 20, quantity: 3, image: 'lamp.jpg', images: ['front.jpg', 'back.jpg'],
}
const customer = { id: 7, roles: ['ROLE_USER'] }
const admin = { id: 8, roles: ['ROLE_ADMIN'] }

const openProduct = (product = lamp, user = null, state = {}) => {
  const requests = fakeServer({
    'GET /public/products/1': product,
    'POST /users/wishlist/1': { message: 'Saved' },
    'POST ': {},
  })
  return { requests, ...renderPage('/en/products/:productId', <ProductDetail />, '/en/products/1', { auth: { user }, ...state }) }
}

beforeEach(() => {
  vi.restoreAllMocks()
  vi.spyOn(toast, 'error')
  vi.spyOn(toast, 'success')
})

describe('Product page', () => {
  it('shows the reduced price next to the old one', async () => {
    openProduct()

    expect(await screen.findByRole('heading', { name: 'Lamp' })).toBeInTheDocument()
    expect(screen.getByText('$40.00')).toBeInTheDocument()
    expect(screen.getByText('$50.00')).toHaveClass('line-through')
    expect(screen.getByText('3 in stock')).toBeInTheDocument()
  })

  it('puts one in the cart', async () => {
    const { store } = openProduct()

    await userEvent.click(await screen.findByTestId('add-to-cart-button'))

    expect(store.getState().carts.cart).toMatchObject([{ productId: 1, quantity: 1, specialPrice: 40 }])
    expect(JSON.parse(localStorage.getItem('cartItems'))).toHaveLength(1)
  })

  it('does not sell what is not in stock', async () => {
    openProduct({ ...lamp, quantity: 0 })

    expect(await screen.findByTestId('add-to-cart-button')).toBeDisabled()
  })

  it('does not sell to an admin', async () => {
    openProduct(lamp, admin)

    await screen.findByRole('heading', { name: 'Lamp' })
    expect(screen.queryByTestId('add-to-cart-button')).not.toBeInTheDocument()
    expect(screen.queryByTestId('wishlist-button')).not.toBeInTheDocument()
  })

  it('saves it to the wish list of a customer', async () => {
    const { requests } = openProduct(lamp, customer)

    await userEvent.click(await screen.findByTestId('wishlist-button'))

    expect(await screen.findByRole('button', { name: 'Saved' })).toBeDisabled()
    expect(requests.sent('POST /users/wishlist/1')).toHaveLength(1)
  })

  it('compares three products at most', async () => {
    const { store } = openProduct(lamp, null, { products: { compareList: [2, 3, 4].map((productId) => ({ productId })) } })

    await userEvent.click(await screen.findByTestId('compare-button'))

    expect(toast.error).toHaveBeenCalledWith('You can compare up to 3 products')
    expect(store.getState().products.compareList).toHaveLength(3)
  })

  it('goes round the pictures', async () => {
    openProduct()
    const shown = () => screen.getByAltText('Lamp').getAttribute('src')
    await screen.findByRole('heading', { name: 'Lamp' })

    await userEvent.click(screen.getByLabelText('Previous image'))
    expect(shown()).toBe('back.jpg')
    await userEvent.click(screen.getByLabelText('Next image'))
    expect(shown()).toBe('front.jpg')
  })

  it('opens the questions', async () => {
    openProduct()

    expect(await screen.findByText('the reviews')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Q&A' }))
    expect(screen.getByText('the questions')).toBeInTheDocument()
  })

  it('says when there is no such product', async () => {
    fakeServer({ 'GET /public/products/1': refuse(404, 'Product 1 does not exist') })
    renderPage('/en/products/:productId', <ProductDetail />, '/en/products/1')

    expect(await screen.findByText('Product 1 does not exist')).toBeInTheDocument()
  })
})

describe('Product card', () => {
  const show = (user = customer, product = lamp) =>
    renderPage('/en/products', <ProductCard {...product} />, '/en/products', { auth: { user } })

  it('opens the product', async () => {
    const { address } = show()

    await userEvent.click(screen.getByAltText('Lamp'))

    expect(address()).toBe('/en/products/1')
  })

  it('compares and saves without leaving the list', async () => {
    fakeServer({ 'POST /users/wishlist/1': { message: 'Saved' } })
    const { store, address } = show()

    await userEvent.click(screen.getByTestId('compare-button'))
    await userEvent.click(screen.getByTestId('wishlist-button'))

    await waitFor(() => expect(store.getState().wishlist.wishlist).toHaveLength(1))
    expect(store.getState().products.compareList).toHaveLength(1)
    expect(address()).toBe('/en/products')
  })

  it('shows how much cheaper it is', () => {
    show()

    expect(screen.getByText('-20%')).toBeInTheDocument()
  })
})
