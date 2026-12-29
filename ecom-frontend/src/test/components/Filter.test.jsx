import { fireEvent, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import Filter from '../../components/products/Filter'
import { fakeServer } from '../fakeServer'
import { renderPage } from './checkoutHarness'

const categories = [{ categoryId: 1, categoryName: 'Home' }, { categoryId: 2, categoryName: 'Garden' }]
const openFilter = (query = '') => {
  const requests = fakeServer({ 'GET /public/products/autocomplete': ['desk lamp', 'floor lamp'] })
  return { requests, ...renderPage('/en/products', <Filter categories={categories} />, `/en/products${query}`) }
}
const search = () => screen.getByPlaceholderText('Search Products')

describe('Filter', () => {
  it('starts from the address', () => {
    openFilter('?keyword=lamp&category=Garden&sortBy=desc')

    expect(search()).toHaveValue('lamp')
    expect(screen.getByRole('combobox')).toHaveTextContent('Garden')
  })

  it('searches at once on Enter and remembers it', async () => {
    const { address } = openFilter('?category=Home')

    await userEvent.type(search(), 'lamp{Enter}')

    expect(address()).toBe('/en/products?category=Home&keyword=lamp')
    expect(JSON.parse(localStorage.getItem('productSearchHistory'))).toEqual(['lamp'])
  })

  it('searches by itself after a pause', async () => {
    const { address } = openFilter()

    fireEvent.change(search(), { target: { value: 'mug' } })

    expect(address()).toBe('/en/products')
    await waitFor(() => expect(address()).toBe('/en/products?keyword=mug'), { timeout: 2000 })
  })

  it('takes a suggestion with the arrows', async () => {
    const { address } = openFilter()
    fireEvent.change(search(), { target: { value: 'lam' } })
    await screen.findByText('floor lamp')

    await userEvent.type(search(), '{ArrowDown}{ArrowDown}{Enter}')

    expect(address()).toBe('/en/products?keyword=floor+lamp')
  })

  it('offers the last searches and forgets one when asked', async () => {
    localStorage.setItem('productSearchHistory', '["mug","lamp"]')
    openFilter()

    await userEvent.click(search())
    await userEvent.click(screen.getAllByLabelText('Remove from history')[0])

    expect(screen.queryByText('mug')).not.toBeInTheDocument()
    expect(JSON.parse(localStorage.getItem('productSearchHistory'))).toEqual(['lamp'])
  })

  it('changes the category and the order without losing the rest', async () => {
    const { address } = openFilter('?keyword=lamp')

    await userEvent.click(screen.getByRole('combobox'))
    await userEvent.click(screen.getByRole('option', { name: 'Garden' }))
    expect(address()).toBe('/en/products?keyword=lamp&category=Garden')

    await userEvent.click(screen.getByRole('button', { name: /Sort/ }))
    expect(address()).toBe('/en/products?keyword=lamp&category=Garden&sortBy=desc')
  })
})
