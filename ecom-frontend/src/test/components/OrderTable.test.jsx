import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import toast from 'react-hot-toast'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import OrderTable from '../../components/admin/orders/OrderTable'
import { fakeServer, refuse } from '../fakeServer'
import { renderPage } from './checkoutHarness'

const orders = [
  { orderId: 1, email: 'ana@shop.test', totalAmount: 80, orderStatus: 'Placed', orderDate: '2026-12-01' },
  { orderId: 2, email: 'ana@shop.test', totalAmount: 20, orderStatus: 'Delivered', orderDate: '2026-11-01' },
  { orderId: 3, email: 'ana@shop.test', totalAmount: 30, orderStatus: 'Delivered', orderDate: '2026-10-01' },
]
const openOrders = (role, routes = {}) => {
  const requests = fakeServer({ 'GET /orders/my-returns': { content: [] }, ...routes })
  renderPage('/en/orders', <OrderTable adminOrder={orders} pagination={{ pageNumber: 0, pageSize: 10, totalElements: 3 }} />,
    '/en/orders', { auth: { user: { id: 1, roles: [role] } } })
  return requests
}
const orderRow = async (id) => (await screen.findByText(String(id), { selector: '[data-field=id] *, [data-field=id]' })).closest('[role=row]')

beforeEach(() => {
  vi.restoreAllMocks()
  vi.spyOn(toast, 'error')
  vi.spyOn(toast, 'success')
  window.URL.createObjectURL = vi.fn(() => 'blob:x')
  window.URL.revokeObjectURL = vi.fn()
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
})

describe('Orders of a customer', () => {
  it('lets them return only what was delivered', async () => {
    const requests = openOrders('ROLE_USER', { 'POST /orders/2/return': {} })

    expect(within(await orderRow(1)).queryByRole('button', { name: 'Return' })).not.toBeInTheDocument()
    await userEvent.click(within(await orderRow(2)).getByRole('button', { name: 'Return' }))
    await userEvent.type(await screen.findByPlaceholderText('Describe the reason for return...'), 'Broken')
    await userEvent.click(screen.getByRole('button', { name: 'Submit Return' }))

    await waitFor(() => expect(toast.success).toHaveBeenCalledWith('Return request submitted'))
    expect(requests.sent('POST /orders/2/return')[0].body).toEqual({ reason: 'Broken' })
  })

  it('asks for a reason', async () => {
    const requests = openOrders('ROLE_USER')

    await userEvent.click(within(await orderRow(2)).getByRole('button', { name: 'Return' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Submit Return' }))

    expect(toast.error).toHaveBeenCalledWith('Please provide a reason for the return')
    expect(requests.sent('POST')).toHaveLength(0)
  })

  it('takes the tracking number of an approved return', async () => {
    const requests = openOrders('ROLE_USER', {
      'GET /orders/my-returns': { content: [{ id: 40, orderId: 3, status: 'APPROVED' }] },
      'PUT /returns/40/tracking': {},
    })

    await userEvent.click(await screen.findByRole('button', { name: 'Add Tracking' }))
    await userEvent.type(await screen.findByPlaceholderText('Tracking number'), 'RO123')
    await userEvent.click(screen.getByRole('button', { name: 'Submit Tracking' }))

    await waitFor(() => expect(requests.sent('PUT /returns/40/tracking')[0]?.body).toEqual({ carrierName: '', trackingNumber: 'RO123' }))
  })

  it('downloads the invoice, or says it could not', async () => {
    openOrders('ROLE_USER', { 'GET /orders/invoice/1': 'pdf', 'GET /orders/invoice/2': refuse(500) })

    await userEvent.click(within(await orderRow(1)).getByRole('button', { name: 'PDF' }))
    await waitFor(() => expect(toast.success).toHaveBeenCalledWith('Invoice downloaded'))

    await userEvent.click(within(await orderRow(2)).getByRole('button', { name: 'PDF' }))
    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('Failed to download invoice'))
  })

  it('has nothing of the admin', async () => {
    openOrders('ROLE_USER')

    await orderRow(1)
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Export CSV' })).not.toBeInTheDocument()
  })
})

describe('Orders of the shop', () => {
  it.each([
    ['ROLE_ADMIN', '/admin/orders/1/status'],
    ['ROLE_SELLER', '/seller/orders/1/status'],
  ])('%s changes the status', async (role, url) => {
    const requests = openOrders(role, { [`PUT ${url}`]: { message: 'Order updated' } })

    await userEvent.click(within(await orderRow(1)).getByRole('button', { name: 'Edit' }))
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByRole('combobox'))
    await userEvent.click(screen.getByText('Packed'))
    await userEvent.click(screen.getByText('Update'))

    await waitFor(() => expect(toast.success).toHaveBeenCalledWith('Order updated'))
    expect(requests.sent('PUT')[0]).toMatchObject({ url, body: { status: 'Packed' } })
  })

  it('exports for the admin', async () => {
    const requests = openOrders('ROLE_ADMIN', { 'GET /admin/orders/export/csv': 'id;total' })

    await userEvent.click(await screen.findByRole('button', { name: 'Export CSV' }))

    await waitFor(() => expect(toast.success).toHaveBeenCalledWith('Orders exported as CSV'))
    expect(requests.sent('GET /admin/orders/export/csv')).toHaveLength(1)
  })
})
