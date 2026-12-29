import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import toast from 'react-hot-toast'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import LogIn from '../../components/auth/LogIn'
import ResetPassword from '../../components/auth/ResetPassword'
import VerifyEmail from '../../components/auth/VerifyEmail'
import { fakeServer, refuse } from '../fakeServer'
import { renderPage } from './checkoutHarness'

beforeEach(() => {
  vi.restoreAllMocks()
  vi.spyOn(toast, 'error')
  vi.spyOn(toast, 'success')
})

describe('Login', () => {
  const signIn = async (password = 'secret') => {
    await userEvent.type(screen.getByLabelText('UserName'), ' ana ')
    await userEvent.type(screen.getByLabelText('Password'), password)
    await userEvent.click(screen.getByRole('button', { name: 'Login' }))
  }

  it('signs the customer in and takes them to the shop', async () => {
    const ana = { id: 7, username: 'ana', roles: ['ROLE_USER'] }
    const requests = fakeServer({ 'POST /auth/signin': ana })
    const { store, address } = renderPage('/en/login', <LogIn />, '/en/login')

    await signIn()

    await waitFor(() => expect(address()).toBe('/en'))
    expect(requests.sent('POST /auth/signin')[0].body).toEqual({ username: 'ana', password: 'secret' })
    expect(store.getState().auth.user).toEqual(ana)
    expect(JSON.parse(localStorage.getItem('auth'))).toEqual(ana)
  })

  it('says why it refused and lets them try again', async () => {
    fakeServer({ 'POST /auth/signin': refuse(401, 'Invalid credentials. 4 attempts remaining.') })
    const { store, address } = renderPage('/en/login', <LogIn />, '/en/login')

    await signIn('wrong')

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('Invalid credentials. 4 attempts remaining.'))
    expect(address()).toBe('/en/login')
    expect(store.getState().auth.user).toBeNull()
    expect(screen.getByRole('button', { name: 'Login' })).toBeEnabled()
  })

  it('asks for the second step before anybody is signed in', async () => {
    fakeServer({ 'POST /auth/signin': { needs2FA: true, temp2FAToken: 'half-way' } })
    const { store } = renderPage('/en/login', <LogIn />, '/en/login')

    await signIn()

    expect(await screen.findByText('Two-Factor Authentication')).toBeInTheDocument()
    expect(store.getState().auth.user).toBeNull()
    expect(localStorage.getItem('auth')).toBeNull()
  })

  it('asks for nothing without a name and a password', async () => {
    const requests = fakeServer()
    renderPage('/en/login', <LogIn />, '/en/login')

    await userEvent.click(screen.getByRole('button', { name: 'Login' }))

    expect(await screen.findByText('*UserName is required')).toBeInTheDocument()
    expect(requests.sent('POST')).toHaveLength(0)
  })

  it('offers only the social logins the shop has keys for', async () => {
    fakeServer({ 'GET /public/auth-providers': ['google'] })
    renderPage('/en/login', <LogIn />, '/en/login')

    expect(await screen.findByRole('link', { name: 'Login with Google' })).toHaveAttribute('href', expect.stringMatching(/\/oauth2\/authorization\/google$/))
    expect(screen.queryByRole('link', { name: 'Login with GitHub' })).not.toBeInTheDocument()
  })
})

describe('the link that resets a password', () => {
  const fill = async (first, second) => {
    const [password, confirmation] = document.querySelectorAll('input[type=password]')
    await userEvent.type(password, first)
    await userEvent.type(confirmation, second)
    await userEvent.click(document.querySelector('button[type=submit]'))
  }

  it('sends the new password with the token of the link', async () => {
    const requests = fakeServer({ 'POST /auth/reset-password': { message: 'Done' } })
    renderPage('/en/reset', <ResetPassword />, '/en/reset?token=abc')

    await fill('new-password-1', 'new-password-1')

    expect(await screen.findByText('Password Reset!')).toBeInTheDocument()
    expect(requests.sent('POST /auth/reset-password')[0].body).toEqual({ token: 'abc', newPassword: 'new-password-1' })
  })

  it('does not send two different passwords', async () => {
    const requests = fakeServer()
    renderPage('/en/reset', <ResetPassword />, '/en/reset?token=abc')

    await fill('new-password-1', 'new-password-2')

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('Passwords do not match!'))
    expect(requests).toHaveLength(0)
  })

  it('explains an expired link', async () => {
    fakeServer({ 'POST /auth/reset-password': refuse(400, 'This link has expired') })
    renderPage('/en/reset', <ResetPassword />, '/en/reset?token=old')

    await fill('new-password-1', 'new-password-1')

    expect(await screen.findByText('This link has expired')).toBeInTheDocument()
  })
})

describe('the link that confirms an email address', () => {
  it('confirms it once', async () => {
    const requests = fakeServer({ 'GET /auth/verify-email': { message: 'Welcome!' } })
    renderPage('/en/verify', <VerifyEmail />, '/en/verify?token=abc')

    expect(await screen.findByText('Welcome!')).toBeInTheDocument()
    expect(requests.map((r) => r.url)).toEqual(['/auth/verify-email?token=abc'])
  })

  it('says when there is no token or the token is no good', async () => {
    fakeServer({ 'GET /auth/verify-email': refuse(400, 'Invalid or expired token') })
    const { unmount } = renderPage('/en/verify', <VerifyEmail />, '/en/verify')
    expect(await screen.findByText('No verification token found in URL.')).toBeInTheDocument()
    unmount()

    renderPage('/en/verify', <VerifyEmail />, '/en/verify?token=old')
    expect(await screen.findByText('Invalid or expired token')).toBeInTheDocument()
  })
})
