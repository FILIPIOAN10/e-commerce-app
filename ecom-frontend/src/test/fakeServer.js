import { AxiosError } from 'axios'
import { afterEach } from 'vitest'
import api from '../api/api'

const realAdapter = api.defaults.adapter

afterEach(() => {
  api.defaults.adapter = realAdapter
  document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT'
})

/** An answer that is not 200, for instance `refuse(409, 'Out of stock')`. */
export const refuse = (status, message) => ({ __status: status, data: { message } })

/**
 * Answers the shop's API client instead of the network, so the client itself
 * (CSRF, sign-in renewal) runs in the tests too.
 *
 * `routes` maps "METHOD /path" to an answer or to a function of the request; the
 * longest path that fits wins. Returns every request made, in order.
 */
export const fakeServer = (routes = {}, { csrf = 'token' } = {}) => {
  if (csrf) document.cookie = `XSRF-TOKEN=${csrf}`
  const requests = []

  api.defaults.adapter = async (config) => {
    const body = typeof config.data === 'string' ? JSON.parse(config.data) : config.data
    const request = { method: config.method.toUpperCase(), url: config.url, params: config.params, body, headers: config.headers }
    requests.push(request)

    const name = `${request.method} ${request.url}`
    const route = Object.keys(routes).filter((r) => name.startsWith(r)).sort((a, b) => b.length - a.length)[0]
    const answer = route === undefined
      ? refuse(404, `no such route in this test: ${name}`)
      : typeof routes[route] === 'function' ? await routes[route](request) : routes[route]

    const status = answer?.__status ?? 200
    const response = { status, data: answer?.__status ? answer.data : answer, headers: {}, config, statusText: '' }
    if (status >= 400) throw new AxiosError(`status ${status}`, 'ERR_BAD_REQUEST', config, null, response)
    return response
  }

  requests.sent = (name) => requests.filter((r) => `${r.method} ${r.url}`.startsWith(name))
  return requests
}
