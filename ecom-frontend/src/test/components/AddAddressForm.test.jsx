import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import toast from 'react-hot-toast'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AddAddressForm from '../../components/checkout/AddAddressForm'
import { fakeServer, refuse } from '../fakeServer'
import { renderPage } from './checkoutHarness'

const setOpen = vi.fn()

const openForm = (routes = {}, address) => {
  const requests = fakeServer({
    'GET /public/geo/cities': ['Cluj-Napoca', 'Turda'],
    'POST /addresses': {},
    'PUT /addresses/': {},
    'GET /users/addresses': [],
    ...routes,
  })
  renderPage('/en/checkout', <AddAddressForm address={address} setOpenAddressModal={setOpen} />, '/en/checkout')
  return requests
}
const field = (id) => document.getElementById(id)
const choose = async (id, option) => {
  await waitFor(() => expect(Array.from(field(id).options ?? []).map((o) => o.value)).toContain(option))
  await userEvent.selectOptions(field(id), option)
}
const fillStreet = async (pincode = '400123') => {
  await userEvent.type(field('buildingName'), 'Block 12')
  await userEvent.type(field('street'), 'Main Street 1')
  await userEvent.type(field('pincode'), pincode)
}
const save = () => userEvent.click(screen.getByRole('button', { name: 'Save Address' }))

describe('Address form', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    setOpen.mockReset()
    vi.spyOn(toast, 'error')
    vi.spyOn(toast, 'success')
  })

  it('saves a new address', async () => {
    const requests = openForm()
    await choose('country', 'Romania')
    await choose('state', 'Cluj County')
    await choose('city', 'Turda')
    await fillStreet()

    await save()

    await waitFor(() => expect(setOpen).toHaveBeenCalledWith(false))
    expect(requests.sent('GET /public/geo/cities')[0].params).toEqual({ country: 'RO', state: 'CJ' })
    expect(requests.sent('POST /addresses')[0].body).toEqual({
      buildingName: 'Block 12', street: 'Main Street 1', pincode: '400123',
      country: 'Romania', state: 'Cluj County', city: 'Turda',
    })
  })

  it('fills in the address being changed', async () => {
    const address = {
      addressId: 9, buildingName: 'Block 12', street: 'Main Street 1', pincode: '400123',
      country: 'Romania', state: 'Cluj County', city: 'Turda',
    }
    const requests = openForm({}, address)
    await waitFor(() => expect(field('city')).toHaveValue('Turda'))

    await save()

    await waitFor(() => expect(requests.sent('PUT /addresses/9')).toHaveLength(1))
    expect(requests.sent('PUT /addresses/9')[0].body).toMatchObject({ state: 'Cluj County', city: 'Turda' })
  })

  it('wants six digits in a Romanian postcode', async () => {
    const requests = openForm()
    await choose('country', 'Romania')
    await choose('state', 'Cluj County')
    await choose('city', 'Turda')
    await fillStreet('4001')

    await save()

    expect(await screen.findByText(/exact 6 cifre/)).toBeInTheDocument()
    expect(requests.sent('POST /addresses')).toHaveLength(0)
  })

  it('lets the city be typed when the list of cities cannot be had', async () => {
    const requests = openForm({ 'GET /public/geo/cities': refuse(503, 'Unavailable') })
    await choose('country', 'Romania')
    await choose('state', 'Cluj County')
    await waitFor(() => expect(field('city').tagName).toBe('INPUT'))
    await userEvent.type(field('city'), 'Turda')
    await fillStreet()

    await save()

    await waitFor(() => expect(requests.sent('POST /addresses')[0]?.body.city).toBe('Turda'))
  })

  it('lets both be typed in a country without regions', async () => {
    const requests = openForm()
    await choose('country', 'Aruba')
    await waitFor(() => expect(field('state').tagName).toBe('INPUT'))
    await userEvent.type(field('state'), 'Aruba')
    await userEvent.type(field('city'), 'Oranjestad')
    await fillStreet()

    await save()

    await waitFor(() =>
      expect(requests.sent('POST /addresses')[0]?.body).toMatchObject({ state: 'Aruba', city: 'Oranjestad' })
    )
  })

  it('stays open with what was typed when the server refuses the address', async () => {
    openForm({ 'POST /addresses': refuse(400, 'Unknown postcode') })
    await choose('country', 'Romania')
    await choose('state', 'Cluj County')
    await choose('city', 'Turda')
    await fillStreet()

    await save()

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('Unknown postcode'))
    expect(setOpen).not.toHaveBeenCalled()
    expect(field('street')).toHaveValue('Main Street 1')
  })
})
