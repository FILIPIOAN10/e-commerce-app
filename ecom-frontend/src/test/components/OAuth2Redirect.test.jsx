import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { configureStore } from '@reduxjs/toolkit'
import { Provider } from 'react-redux'
import { BrowserRouter, Route, Routes } from 'react-router-dom'

const trigger = vi.fn()
let session = {}
vi.mock('../../store/api/authApi', () => ({
  useLazyGetUserDetailsQuery: () => [trigger, session],
}))
vi.mock('../../api/api', () => ({ default: { get: vi.fn(), post: vi.fn() } }))

import api from '../../api/api'
import OAuth2Redirect from '../../components/shared/OAuth2Redirect'

const arriveAt = (url) => {
  window.history.pushState({}, '', url)
  const actions = []
  const store = configureStore({ reducer: (state = {}, action) => { actions.push(action); return state } })
  render(
    <Provider store={store}>
      <BrowserRouter>
        <Routes>
          <Route path="/:lang/oauth2/redirect" element={<OAuth2Redirect />} />
          <Route path="*" element={<p>elsewhere</p>} />
        </Routes>
      </BrowserRouter>
    </Provider>
  )
  return actions
}

describe('the page a social login comes back to', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    session = {}
  })
  afterEach(() => window.history.pushState({}, '', '/'))

  it('loads the user when the login already opened a session', () => {
    arriveAt('/en/oauth2/redirect')

    expect(trigger).toHaveBeenCalledTimes(1)
    expect(screen.queryByLabelText('Authentication Code')).not.toBeInTheDocument()
  })

  it('goes back to the login page in the same language when there is no session', async () => {
    session = { isError: true, error: { status: 401 } }
    arriveAt('/en/oauth2/redirect')

    await waitFor(() => expect(window.location.pathname).toBe('/en/login'))
  })

  it('asks for the 2FA code, signs in with it, and drops the challenge from the address', async () => {
    api.post.mockResolvedValue({ data: { id: 7, username: 'ana' } })
    const actions = arriveAt('/en/oauth2/redirect#challenge=abc.def')

    expect(trigger).not.toHaveBeenCalled()
    expect(window.location.hash).toBe('')
    fireEvent.change(screen.getByLabelText('Authentication Code'), { target: { value: '123456' } })
    fireEvent.click(screen.getByText('Verify & Login'))

    await waitFor(() => expect(api.post).toHaveBeenCalledWith(
      '/auth/public/verify-2fa-login', { code: 123456, jwtToken: 'abc.def' }))
    await waitFor(() => expect(actions).toContainEqual(
      { type: 'LOGIN_USER', payload: { id: 7, username: 'ana' } }), { timeout: 3000 })
    expect(window.location.pathname).toMatch(/^\/en\/?$/)
  })
})
