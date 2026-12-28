import { test, expect } from '@playwright/test'
import { loginAsAdmin, createCategory, createProduct } from './helpers/api'

test.describe('Guest checkout flow', () => {
  let product

  test.beforeAll(async () => {
    await loginAsAdmin()
    const category = await createCategory(`Guest Category ${Date.now()}`)
    product = await createProduct(category.categoryId, {
      productName: `Guest Product ${Date.now()}`,
      description: 'A product for guest checkout testing',
      quantity: 10,
      price: 59.99,
      discount: 0,
      specialPrice: 59.99,
      tags: 'guest, e2e',
      image: 'cal.png',
    })
  })

  test('guest can add product to cart and complete checkout', async ({ page }) => {
    await page.goto(`/en/products/${product.productId}`)
    await page.waitForSelector('h1', { timeout: 10000 })

    const addToCartBtn = page.locator('button:has-text("Add to Cart")').first()
    if (await addToCartBtn.isVisible({ timeout: 5000 }).catch(() => false)) {
      await addToCartBtn.click()
      await page.waitForTimeout(1000)
    }

    await page.goto('/en/guest-checkout')
    await expect(page).toHaveURL(/\/guest-checkout/, { timeout: 10000 })
    await expect(page.locator('text=Guest Checkout')).toBeVisible()

    const uniqueEmail = `guest_${Date.now()}@test.com`
    await page.fill('input[name="email"]', uniqueEmail)
    await page.fill('input[name="buildingName"]', 'Building 1')
    await page.fill('input[name="street"]', 'Main Street 1')
    await page.fill('input[name="city"]', 'Bucharest')
    await page.fill('input[name="state"]', 'Bucharest')
    await page.fill('input[name="country"]', 'Romania')
    await page.fill('input[name="pincode"]', '123456')

    // The server's total: shipping and VAT included, so more than the product.
    const shown = await page.getByTestId('guest-total').innerText()
    expect(Number(shown.replace(/[^\d.]/g, ''))).toBeGreaterThan(59.99)

    await page.click('button:has-text("Place Order")')

    // The guest lands on the order just placed, for the total that was shown.
    await expect(page).toHaveURL(/track-order/, { timeout: 15000 })
    await expect(page.getByText(/Order #\d+ is placed/)).toBeVisible()
    await expect(page.getByText(shown, { exact: true })).toBeVisible()
    const orderId = (await page.getByText(/Order #\d+ is placed/).innerText()).match(/#(\d+)/)[1]

    // The cart is gone for good, not only until the next page load.
    await page.goto('/en/guest-checkout')
    await expect(page.getByText('Your cart is empty')).toBeVisible()

    // Later, from the link in the email: the number is filled in, the email is asked.
    await page.goto(`/en/track-order?order=${orderId}`)
    await page.getByLabel('Email', { exact: true }).fill('someone.else@test.com')
    await page.getByRole('button', { name: 'Track', exact: true }).click()
    await expect(page.getByText('We could not find a guest order with this number and email.')).toBeVisible()

    await page.getByLabel('Email', { exact: true }).fill(uniqueEmail)
    await page.getByRole('button', { name: 'Track', exact: true }).click()
    await expect(page.getByText(shown, { exact: true })).toBeVisible()
  })
})
