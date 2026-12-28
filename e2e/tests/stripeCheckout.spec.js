import { test, expect } from '@playwright/test'
import { createAddress, createCategory, createCoupon, createProduct, loginAs, loginAsAdmin } from './helpers/api'
import { login } from './helpers/auth'

// Everything is real except Stripe: its script in the page, and the two backend
// calls that would reach it. What is tested is the trip out and back, because the
// return is a full page load and used to lose the coupon the customer paid with.
const ORDER_CONFIRM = '**/api/order/users/payments/online'

test.describe('Stripe checkout', () => {
  const stamp = Date.now()
  const coupon = `E2E${stamp}`
  const buildingName = `Building ${stamp}`
  let product
  let address

  test.beforeAll(async () => {
    await loginAsAdmin()
    const category = await createCategory(`Stripe Category ${stamp}`)
    product = await createProduct(category.categoryId, {
      productName: `Stripe Product ${stamp}`,
      description: 'A product for the Stripe checkout test',
      quantity: 10,
      price: 100,
      discount: 0,
      specialPrice: 100,
    })
    await createCoupon(coupon, 10)
    await loginAs('user1', 'password1')
    address = await createAddress({
      buildingName, street: 'Main Street 1', city: 'Bucharest', state: 'Bucharest', country: 'Romania', pincode: '010101',
    })
  })

  test.beforeEach(async ({ page }) => {
    await page.addInitScript(() => {
      const element = { mount() {}, on() { return this }, off() {}, once() {}, update() {}, destroy() {}, unmount() {} }
      window.Stripe = () => ({
        elements: () => ({ create: () => element, getElement: () => null, submit: async () => ({}), update() {}, fetchUpdates: async () => ({}) }),
        createToken() {},
        createPaymentMethod() {},
        confirmCardPayment() {},
        _registerWrapper() {},
        registerAppInfo() {},
        confirmPayment: async ({ confirmParams }) => {
          window.location.href = `${confirmParams.return_url}?payment_intent=pi_e2e&payment_intent_client_secret=pi_e2e_secret_x&redirect_status=succeeded`
          return new Promise(() => {})
        },
      })
    })
  })

  test('the coupon survives the trip to Stripe, and a refused order is not called a success', async ({ page }) => {
    let summary
    page.on('response', async (response) => {
      if (response.url().endsWith('/api/order/preview') && response.ok()) summary = await response.json()
    })
    const payments = []
    await page.route('**/api/order/stripe-client-secret', async (route) => {
      payments.push(route.request().postDataJSON())
      await route.fulfill({ json: { clientSecret: 'pi_e2e_secret_x', amount: summary.totalAmount, currency: 'usd' } })
    })
    const orders = []
    await page.route(ORDER_CONFIRM, async (route) => {
      orders.push(route.request().postDataJSON())
      await (orders.length === 1
        ? route.fulfill({ status: 400, json: { message: 'Payment amount does not match order total', status: false } })
        : route.fulfill({ status: 201, json: { orderId: 4242, totalAmount: summary.totalAmount } }))
    })

    await login(page, 'user1', 'password1')
    await page.goto(`/en/products/${product.productId}`)
    await page.getByTestId('add-to-cart-button').click()
    await page.waitForTimeout(1000)

    await page.goto('/en/checkout')
    await page.getByText(buildingName).click()
    await page.getByRole('button', { name: 'Proceed' }).click()
    await page.getByLabel('Stripe').check()
    await page.getByRole('button', { name: 'Proceed' }).click()
    await page.getByPlaceholder(/Enter coupon code/).fill(coupon)
    await page.getByRole('button', { name: 'Add', exact: true }).click()
    await expect(page.getByText(`Coupons (${coupon})`)).toBeVisible()
    await expect.poll(() => summary?.appliedCoupons).toEqual([coupon])
    await page.getByRole('button', { name: 'Proceed' }).click()

    // The server's total, not the price of the cart.
    const total = `$${summary.totalAmount.toFixed(2)}`
    expect(summary.totalAmount).not.toBe(summary.subtotal)
    await expect(page.getByRole('button', { name: `Pay ${total}` })).toBeVisible()

    // A reload in the middle of the payment step keeps the coupon as well.
    await page.reload()
    await expect(page.getByRole('button', { name: `Pay ${total}` })).toBeVisible()
    expect(payments.map((payment) => payment.couponCodes)).toEqual(payments.map(() => [coupon]))
    await page.getByRole('button', { name: `Pay ${total}` }).click()

    // Paid, but the server refused the order.
    await expect(page).toHaveURL(/order-confirm/)
    await expect(page.getByText('Your order is not registered yet')).toBeVisible()
    await expect(page.getByText('Order confirmed!')).toBeHidden()
    expect(orders[0]).toMatchObject({ pgPaymentId: 'pi_e2e', addressId: address.addressId, couponCodes: [coupon] })

    await page.getByRole('button', { name: 'Check again' }).click()
    await expect(page.getByText('Order confirmed!')).toBeVisible()
    await expect(page.getByText(`${total} for order #4242`)).toBeVisible()

    await page.reload()
    await expect(page.getByText(`${total} for order #4242`)).toBeVisible()
    expect(orders).toHaveLength(2)
  })

  test('a declined card is not a success, and places no order', async ({ page }) => {
    let orders = 0
    await page.route(ORDER_CONFIRM, (route) => { orders += 1; return route.abort() })
    await login(page, 'user1', 'password1')
    await page.goto('/en/checkout/order-confirm?payment_intent=pi_no&redirect_status=failed')

    await expect(page.getByText('Payment failed')).toBeVisible()
    expect(orders).toBe(0)
  })
})
