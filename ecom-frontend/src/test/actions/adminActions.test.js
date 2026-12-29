import { configureStore } from '@reduxjs/toolkit'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  addNewDashboardSeller, createCategoryDashboardAction, createCouponAction, createPromoCampaign,
  deleteCategoryDashboardAction, deleteCouponAction, deleteProduct, deletePromoCampaign, importProducts,
  updateCategoryDashboardAction, updateCouponAction, updatePromoCampaign,
} from '../../store/actions'
import { apiSlice } from '../../store/api/apiSlice'
import { errorReducer } from '../../store/reducers/errorReducer'
import { productReducer } from '../../store/reducers/ProductReducer'
import { fakeServer, refuse } from '../fakeServer'

const toast = { success: vi.fn(), error: vi.fn() }
const setOpen = vi.fn()
const setLoader = vi.fn()
const reset = vi.fn()

const shop = () => {
  const store = configureStore({
    reducer: { products: productReducer, errors: errorReducer, [apiSlice.reducerPath]: apiSlice.reducer },
    middleware: (defaults) => defaults().concat(apiSlice.middleware),
  })
  store.dispatch({ type: 'FETCH_CATEGORIES', payload: [{ categoryId: 1 }, { categoryId: 2 }], totalElements: 2 })
  store.dispatch({ type: 'FETCH_PRODUCTS', payload: [{ productId: 6 }, { productId: 7 }], totalElements: 2 })
  return store
}
const categoryIds = (store) => store.getState().products.categories.map((c) => c.categoryId)

beforeEach(() => vi.clearAllMocks())

describe('deleting a category', () => {
  it('takes it off the list once the server has deleted it', async () => {
    fakeServer({ 'DELETE /admin/categories/1': {} })
    const store = shop()

    await store.dispatch(deleteCategoryDashboardAction(setOpen, 1, toast))

    expect(categoryIds(store)).toEqual([2])
    expect(setOpen).toHaveBeenCalledWith(false)
  })

  it('keeps it on the list when the server refuses', async () => {
    fakeServer({ 'DELETE /admin/categories/1': refuse(409, 'The category still has products') })
    const store = shop()

    await store.dispatch(deleteCategoryDashboardAction(setOpen, 1, toast))

    expect(toast.error).toHaveBeenCalledWith('The category still has products')
    expect(categoryIds(store)).toEqual([1, 2])
  })
})

describe('deleting a product', () => {
  it.each([[true, '/admin/products/6'], [false, '/seller/products/6']])('admin: %s', async (isAdmin, url) => {
    const requests = fakeServer({ [`DELETE ${url}`]: {} })
    const store = shop()

    await store.dispatch(deleteProduct(setLoader, 6, toast, setOpen, isAdmin))

    expect(requests).toHaveLength(1)
    expect(store.getState().products.products.map((p) => p.productId)).toEqual([7])
  })

  it('keeps it when the server refuses', async () => {
    fakeServer({ 'DELETE /admin/products/6': refuse(409, 'It is in an open order') })
    const store = shop()

    await store.dispatch(deleteProduct(setLoader, 6, toast, setOpen, true))

    expect(store.getState().products.products).toHaveLength(2)
    expect(setOpen).not.toHaveBeenCalled()
    expect(setLoader).toHaveBeenLastCalledWith(false)
  })
})

describe('a new seller', () => {
  it('closes the form when made', async () => {
    fakeServer({ 'POST /auth/signup': {} })

    await shop().dispatch(addNewDashboardSeller({ username: 'mia' }, toast, reset, setOpen, setLoader))

    expect(reset).toHaveBeenCalled()
    expect(setOpen).toHaveBeenCalledWith(false)
  })

  it('keeps the form open when refused', async () => {
    fakeServer({ 'POST /auth/signup': refuse(409, 'Username is taken') })

    await shop().dispatch(addNewDashboardSeller({ username: 'mia' }, toast, reset, setOpen, setLoader))

    expect(toast.error).toHaveBeenCalledWith('Username is taken')
    expect(setOpen).not.toHaveBeenCalled()
    expect(setLoader).toHaveBeenLastCalledWith(false)
  })
})

// Each says what happened, in the server's words when it refused.
describe.each([
  ['a coupon made', 'POST /admin/coupons', () => createCouponAction({}, toast, setOpen)],
  ['a coupon changed', 'PUT /admin/coupons/4', () => updateCouponAction(4, {}, toast, setOpen)],
  ['a coupon deleted', 'DELETE /admin/coupons/4', () => deleteCouponAction(4, toast, setOpen)],
  ['a campaign made', 'POST /admin/promo-campaigns', () => createPromoCampaign({}, toast)],
  ['a campaign changed', 'PUT /admin/promo-campaigns/4', () => updatePromoCampaign(4, {}, toast)],
  ['a campaign deleted', 'DELETE /admin/promo-campaigns/4', () => deletePromoCampaign(4, toast)],
  ['products imported', 'POST /admin/products/import', () => importProducts(new File([''], 'p.csv'), toast)],
])('%s', (_, route, action) => {
  it('is confirmed', async () => {
    fakeServer({ [route]: { message: 'Done' } })
    const store = shop()

    await store.dispatch(action())

    expect(toast.success).toHaveBeenCalledTimes(1)
    expect(store.getState().errors.isLoading).toBe(false)
  })

  it('is refused', async () => {
    fakeServer({ [route]: refuse(400, 'Not like this') })
    const store = shop()

    await store.dispatch(action())

    expect(toast.error).toHaveBeenCalledWith('Not like this')
    expect(toast.success).not.toHaveBeenCalled()
    expect(setOpen).not.toHaveBeenCalled()
    expect(store.getState().errors.isLoading).toBe(false)
  })
})

describe('a category', () => {
  it('is made and changed', async () => {
    const requests = fakeServer({
      'POST /admin/categories': {}, 'PUT /admin/categories/1': {}, 'GET /public/categories': { content: [] },
    })
    const store = shop()

    await store.dispatch(createCategoryDashboardAction({ categoryName: 'Garden' }, setOpen, reset, toast))
    await store.dispatch(updateCategoryDashboardAction({ categoryName: 'Gardens' }, setOpen, 1, reset, toast))

    expect(requests.sent('POST /admin/categories')[0].body).toEqual({ categoryName: 'Garden' })
    expect(requests.sent('PUT /admin/categories/1')[0].body).toEqual({ categoryName: 'Gardens' })
    expect(setOpen).toHaveBeenCalledTimes(2)
  })
})
