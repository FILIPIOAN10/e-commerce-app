import { render, screen } from '@testing-library/react'
import { Provider } from 'react-redux'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { describe, expect, it } from 'vitest'
import PrivateRoute from '../../components/PrivateRoute'
import { LanguageContext } from '../../context/LanguageContext'

const user = (...roles) => ({ id: 1, roles })

const open = (path, who, guard) => {
  const state = { auth: { user: who } }
  const store = { getState: () => state, subscribe: () => () => {}, dispatch: () => {} }
  render(
    <Provider store={store}>
      <LanguageContext.Provider value="en">
        <MemoryRouter initialEntries={[path]}>
          <Routes>
            <Route path="/en" element={<p>home</p>} />
            <Route path="/en/login" element={guard.publicPage ? <PrivateRoute {...guard} /> : <p>login</p>}>
              <Route index element={<p>the page</p>} />
            </Route>
            <Route element={<PrivateRoute {...guard} />}>
              <Route path="*" element={<p>the page</p>} />
            </Route>
          </Routes>
        </MemoryRouter>
      </LanguageContext.Provider>
    </Provider>
  )
}

describe('PrivateRoute', () => {
  it.each([
    ['a visitor', '/en/checkout', null, {}, 'login'],
    ['a customer', '/en/checkout', user('ROLE_USER'), {}, 'the page'],
    ['a visitor on the admin side', '/en/admin/orders', null, { adminOnly: true }, 'login'],
    ['a customer on the admin side', '/en/admin/orders', user('ROLE_USER'), { adminOnly: true }, 'home'],
    ['a seller at the orders', '/en/admin/orders', user('ROLE_SELLER'), { adminOnly: true }, 'the page'],
    ['a seller at the products', '/en/admin/products', user('ROLE_SELLER'), { adminOnly: true }, 'the page'],
    ['a seller at the users', '/en/admin/users', user('ROLE_SELLER'), { adminOnly: true }, 'home'],
    ['an admin at the users', '/en/admin/users', user('ROLE_ADMIN'), { adminOnly: true }, 'the page'],
    ['a signed-in customer at the login page', '/en/login', user('ROLE_USER'), { publicPage: true }, 'home'],
    ['a visitor at the login page', '/en/login', null, { publicPage: true }, 'the page'],
  ])('%s', (_, path, who, guard, seen) => {
    open(path, who, guard)
    expect(screen.getByText(seen)).toBeInTheDocument()
  })
})
