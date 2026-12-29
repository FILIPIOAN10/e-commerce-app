import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import toast from 'react-hot-toast'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AddCouponForm from '../../components/admin/coupons/AddCouponForm'
import AddProductForm from '../../components/admin/products/AddProductForm'
import ImageUploadForm from '../../components/admin/products/ImageUploadForm'
import { fakeServer, refuse } from '../fakeServer'
import { renderPage } from './checkoutHarness'

const setOpen = vi.fn()
const as = (role) => ({ auth: { user: { id: 1, roles: [role] } } })
const show = (form, role = 'ROLE_ADMIN') => renderPage('/en/admin', form, '/en/admin', as(role))
const type = async (id, text) => {
  await userEvent.clear(document.getElementById(id))
  await userEvent.type(document.getElementById(id), text)
}

beforeEach(() => {
  vi.restoreAllMocks()
  setOpen.mockReset()
  vi.spyOn(toast, 'error')
  vi.spyOn(toast, 'success')
})

describe('Product form', () => {
  const categories = { 'GET /public/categories': { content: [{ categoryId: 3, categoryName: 'Home' }] } }
  const fill = async () => {
    await screen.findByText('Home')
    await type('productName', 'Desk lamp')
    await type('price', '49.99')
    await type('quantity', '5')
    await type('discount', '15')
    await userEvent.type(screen.getByPlaceholderText('Add product description ...'), 'A lamp for the desk')
  }

  it.each([['ROLE_ADMIN', '/admin'], ['ROLE_SELLER', '/seller']])('%s adds a product, price worked out to the cent', async (role, side) => {
    const url = `${side}/categories/3/product`
    const requests = fakeServer({ ...categories, [`POST ${url}`]: {} })
    show(<AddProductForm setOpen={setOpen} />, role)
    await fill()
    expect(document.getElementById('specialPrice')).toHaveValue(42.49)

    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(setOpen).toHaveBeenCalledWith(false))
    expect(requests.sent('POST')[0]).toMatchObject({
      url, body: { productName: 'Desk lamp', price: 49.99, quantity: 5, discount: 15, specialPrice: 42.49 },
    })
  })

  it('says why the server refused the product', async () => {
    fakeServer({ ...categories, 'POST /admin/categories/3/product': refuse(409, 'Desk lamp already exists') })
    show(<AddProductForm setOpen={setOpen} />)
    await fill()

    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('Desk lamp already exists'))
    expect(setOpen).not.toHaveBeenCalled()
  })

  it('changes a product', async () => {
    const requests = fakeServer({ 'PUT /admin/products/6': {} })
    const product = { id: 6, productName: 'Lamp', price: 10, quantity: 1, discount: 0, description: 'A lamp for the desk' }
    show(<AddProductForm setOpen={setOpen} update product={product} />)

    await type('quantity', '8')
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(requests.sent('PUT /admin/products/6')[0]?.body).toMatchObject({ quantity: 8, price: 10 }))
  })
})

describe('Product picture', () => {
  const picture = new File(['x'], 'lamp.png', { type: 'image/png' })
  const upload = async (answer) => {
    fakeServer({ 'PUT /admin/products/6/image': answer })
    show(<ImageUploadForm setOpen={setOpen} product={{ id: 6 }} />)
    await userEvent.upload(document.querySelector('input[type=file]'), picture)
    await userEvent.click(document.querySelector('button[type=submit]'))
  }

  it('is saved', async () => {
    await upload({})

    await waitFor(() => expect(setOpen).toHaveBeenCalledWith(false))
  })

  it('can be tried again after an error', async () => {
    await upload(refuse(413, 'The picture is too large'))

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('The picture is too large'))
    expect(document.querySelector('button[type=submit]')).toBeEnabled()
  })
})

describe('Coupon form', () => {
  it('makes a coupon', async () => {
    const requests = fakeServer({ 'POST /admin/coupons': {} })
    show(<AddCouponForm setOpen={setOpen} />)
    await type('code', 'winter')
    await type('discountPercent', '25')
    await type('expiryDate', '2027-02-01')

    await userEvent.click(screen.getByRole('button', { name: 'Create Coupon' }))

    await waitFor(() => expect(setOpen).toHaveBeenCalledWith(false))
    expect(requests.sent('POST /admin/coupons')[0].body).toEqual({
      code: 'WINTER', discountPercent: 25, expiryDate: '2027-02-01', maxUses: 100, active: true,
    })
  })

  it('refuses more than 100%', async () => {
    const requests = fakeServer()
    show(<AddCouponForm setOpen={setOpen} />)
    await type('code', 'winter')
    await type('discountPercent', '150')
    await type('expiryDate', '2027-02-01')

    await userEvent.click(screen.getByRole('button', { name: 'Create Coupon' }))

    expect(await screen.findByText('Maximum value is 100')).toBeInTheDocument()
    expect(requests).toHaveLength(0)
  })
})
