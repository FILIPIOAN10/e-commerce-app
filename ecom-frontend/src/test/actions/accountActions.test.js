import { configureStore } from '@reduxjs/toolkit'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  addReview, addUpdateUserAddress, changePassword, clearCoupon, deleteReview, deleteUserAddress, markReviewHelpful,
  previewOrder, registerNewUser, removeCoupon, removeFromWishlist, updateProfile, updateReview, uploadAvatar, validateCoupon,
} from '../../store/actions'
import { authReducer } from '../../store/reducers/authReducer'
import couponReducer from '../../store/reducers/couponReducer'
import { errorReducer } from '../../store/reducers/errorReducer'
import reviewReducer from '../../store/reducers/reviewReducer'
import wishlistReducer from '../../store/reducers/wishlistReducer'
import { fakeServer, refuse } from '../fakeServer'

const toast = { success: vi.fn(), error: vi.fn() }
const close = vi.fn()
const setLoader = vi.fn()
const reset = vi.fn()
const ana = { id: 7, username: 'ana', email: 'ana@shop.test', roles: ['ROLE_USER'] }

const shop = (state = {}) =>
  configureStore({
    reducer: { auth: authReducer, coupon: couponReducer, errors: errorReducer, review: reviewReducer, wishlist: wishlistReducer },
    preloadedState: { auth: { user: ana, address: [], selectedUserCheckoutAddress: { addressId: 9 } }, ...state },
  })

beforeEach(() => vi.clearAllMocks())

describe('coupons', () => {
  const applied = { appliedCoupons: ['TEN'], discountAmount: 10 }

  it('adds a coupon to those already applied', async () => {
    fakeServer({ 'POST /coupons/validate': { coupon: { code: 'WINTER' }, discountAmount: 20 } })
    const store = shop({ coupon: applied })

    await store.dispatch(validateCoupon('winter', 100, toast))

    expect(store.getState().coupon).toMatchObject({ appliedCoupons: ['TEN', 'WINTER'], discountAmount: 20, finalAmount: 80 })
  })

  it('does not apply the same one twice', async () => {
    fakeServer({ 'POST /coupons/validate': { coupon: { code: 'TEN' }, discountAmount: 10 } })
    const store = shop({ coupon: applied })

    await store.dispatch(validateCoupon('ten', 100, toast))

    expect(toast.error).toHaveBeenCalledWith('Coupon already applied')
    expect(store.getState().coupon.appliedCoupons).toEqual(['TEN'])
  })

  // The page asks for the prices as it opens. That answer, when slow, used to land
  // after a coupon was applied and take it off again: the customer paid in full.
  it('is not taken off by an older answer that comes late', async () => {
    let answerTheFirst
    fakeServer({
      'POST /order/preview': ({ body }) => {
        const prices = { discountAmount: body.couponCodes.length * 20, totalAmount: 100, shippingCost: 0, appliedCoupons: body.couponCodes }
        return prices.appliedCoupons.length ? prices : new Promise((resolve) => { answerTheFirst = () => resolve(prices) })
      },
      'POST /coupons/validate': { coupon: { code: 'WINTER' }, discountAmount: 20 },
    })
    const store = shop()

    const first = store.dispatch(previewOrder(9))
    await store.dispatch(validateCoupon('winter', 100, toast))
    await store.dispatch(previewOrder(9))
    answerTheFirst()
    await first

    expect(store.getState().coupon).toMatchObject({ appliedCoupons: ['WINTER'], discountAmount: 20 })
  })

  it('takes them off', () => {
    const store = shop({ coupon: { ...applied, appliedCoupons: ['TEN', 'WINTER'] } })

    store.dispatch(removeCoupon('TEN'))
    expect(store.getState().coupon.appliedCoupons).toEqual(['WINTER'])
    store.dispatch(clearCoupon())
    expect(store.getState().coupon.appliedCoupons).toEqual([])
  })
})

describe('the profile', () => {
  it('keeps the roles and tells the customer to confirm a new email address', async () => {
    fakeServer({ 'PUT /users/profile': { email: 'new@shop.test', phone: '0700' } })
    const store = shop()

    await store.dispatch(updateProfile({}, toast, setLoader))

    expect(store.getState().auth.user).toMatchObject({ email: 'new@shop.test', phone: '0700', roles: ['ROLE_USER'] })
    expect(toast.success.mock.calls[0][0]).toContain('Open the link we sent to new@shop.test')
  })

  it('shows the new picture', async () => {
    fakeServer({ 'POST /users/profile/avatar': { avatarUrl: 'ana.png' } })
    const store = shop()

    await store.dispatch(uploadAvatar(new File([''], 'ana.png'), toast, setLoader))

    expect(store.getState().auth.user.avatarUrl).toBe('ana.png')
  })
})

describe('addresses', () => {
  it('forgets the address chosen for checkout when an address is deleted', async () => {
    fakeServer({ 'DELETE /addresses/9': {}, 'GET /users/addresses': [] })
    const store = shop()

    await store.dispatch(deleteUserAddress(toast, 9, close))

    expect(store.getState().auth.selectedUserCheckoutAddress).toBeNull()
    expect(close).toHaveBeenCalledWith(false)
  })

  it('shows a saved address in the list', async () => {
    fakeServer({ 'POST /addresses': {}, 'GET /users/addresses': [{ addressId: 10 }] })
    const store = shop()

    await store.dispatch(addUpdateUserAddress({}, toast, undefined, close))

    await vi.waitFor(() => expect(store.getState().auth.address).toEqual([{ addressId: 10 }]))
  })
})

describe('the wish list', () => {
  it('lets a product go', async () => {
    fakeServer({ 'DELETE /users/wishlist/1': { message: 'Removed' } })
    const store = shop({ wishlist: { wishlist: [{ productId: 1 }, { productId: 2 }] } })

    await store.dispatch(removeFromWishlist(1, toast))

    expect(store.getState().wishlist.wishlist).toEqual([{ productId: 2 }])
  })
})

// Each says what happened, in the server's words when it refused.
describe.each([
  ['a review written', 'POST /users/reviews/1', () => addReview(1, 5, 'Good', toast)],
  ['a review changed', 'PUT /users/reviews/1', () => updateReview(1, 4, 'Fine', toast)],
  ['a review deleted', 'DELETE /users/reviews/1', () => deleteReview(1, toast)],
  ['a helpful review', 'POST /users/reviews/3/helpful', () => markReviewHelpful(1, 3, toast)],
  ['a new password', 'POST /users/profile/change-password', () => changePassword({}, toast, setLoader, reset)],
  ['a new account', 'POST /auth/signup', () => registerNewUser({ role: 'ROLE_USER' }, toast, reset, vi.fn(), setLoader)],
])('%s', (_, route, action) => {
  const reviews = { 'GET /public/products/1/reviews': { content: [] } }

  it('is confirmed', async () => {
    fakeServer({ ...reviews, [route]: { message: 'Done' } })

    await shop().dispatch(action())

    expect(toast.success).toHaveBeenCalledWith('Done')
  })

  it('is refused', async () => {
    fakeServer({ ...reviews, [route]: refuse(400, 'Not like this') })

    await shop().dispatch(action())

    expect(toast.error).toHaveBeenCalledWith('Not like this')
    expect(reset).not.toHaveBeenCalled()
  })
})
