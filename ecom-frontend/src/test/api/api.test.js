import { beforeEach, describe, expect, it } from 'vitest'
import api from '../../api/api'
import { fakeServer, refuse } from '../fakeServer'

describe('the API client', () => {
  // On the login page already, so ending a session does not leave the page (jsdom cannot).
  beforeEach(() => {
    window.history.pushState({}, '', '/en/login')
    localStorage.setItem('auth', '{"id":1}')
  })

  it('renews an expired sign-in once for all the requests that met it, and repeats them', async () => {
    let renewed = false
    const requests = fakeServer({
      'GET /carts/users/cart': () => (renewed ? 'cart' : refuse(401)),
      'GET /users/addresses': () => (renewed ? 'addresses' : refuse(401)),
      'POST /auth/refresh': () => { renewed = true; return {} },
    })

    const answers = await Promise.all([api.get('/carts/users/cart'), api.get('/users/addresses')])

    expect(answers.map((a) => a.data)).toEqual(['cart', 'addresses'])
    expect(requests.sent('POST /auth/refresh')).toHaveLength(1)
    expect(localStorage.getItem('auth')).not.toBeNull()
  })

  it('forgets the customer when the session cannot be renewed', async () => {
    fakeServer({ 'GET /users/addresses': refuse(401), 'POST /auth/refresh': refuse(401) })

    await expect(api.get('/users/addresses')).rejects.toMatchObject({ response: { status: 401 } })

    expect(localStorage.getItem('auth')).toBeNull()
  })

  it('does not take a wrong password for an expired session', async () => {
    const requests = fakeServer({ 'POST /auth/signin': refuse(401, 'Invalid credentials') })

    await expect(api.post('/auth/signin', {})).rejects.toMatchObject({ response: { status: 401 } })

    expect(requests.sent('POST /auth/refresh')).toHaveLength(0)
  })

  it('gives up after one repeat', async () => {
    const requests = fakeServer({ 'GET /users/addresses': refuse(401), 'POST /auth/refresh': {} })

    await expect(api.get('/users/addresses')).rejects.toMatchObject({ response: { status: 401 } })

    expect(requests.sent('GET /users/addresses')).toHaveLength(2)
  })

  it('fetches a CSRF token before the first write, once, and sends it', async () => {
    const requests = fakeServer(
      {
        'GET /public/csrf': () => { document.cookie = 'XSRF-TOKEN=fresh'; return {} },
        'POST /cart/create': {},
      },
      { csrf: null }
    )

    await Promise.all([api.post('/cart/create', []), api.post('/cart/create', [])])

    expect(requests.sent('GET /public/csrf')).toHaveLength(1)
    expect(requests.sent('POST /cart/create').map((r) => r.headers['X-XSRF-TOKEN'])).toEqual(['fresh', 'fresh'])
  })
})
