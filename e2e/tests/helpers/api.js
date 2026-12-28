const API_BASE = process.env.API_BASE_URL || 'http://localhost:8080/api'

// Simple in-memory cookie jar so that the XSRF-TOKEN (and any session cookies)
// flow between requests the same way a browser would.
const cookies = {}

function parseSetCookie(raw) {
  const firstPart = (raw || '').split(';')[0].trim()
  const eq = firstPart.indexOf('=')
  if (eq === -1) return null
  const name = firstPart.slice(0, eq).trim()
  const value = firstPart.slice(eq + 1).trim()
  const lower = raw.toLowerCase()
  if (!value || lower.includes('max-age=0')) {
    delete cookies[name]
    return null
  }
  cookies[name] = value
  return { name, value }
}

function updateCookies(setCookieHeaders) {
  if (!setCookieHeaders) return
  const entries = Array.isArray(setCookieHeaders) ? setCookieHeaders : [setCookieHeaders]
  for (const raw of entries) {
    if (raw) parseSetCookie(raw)
  }
}

function cookieHeader() {
  return Object.entries(cookies)
    .map(([name, value]) => `${name}=${value}`)
    .join('; ')
}

function csrfHeader() {
  const xsrf = cookies['XSRF-TOKEN']
  if (!xsrf) return {}
  return {
    'X-CSRF-TOKEN': xsrf,
    'X-XSRF-TOKEN': xsrf,
  }
}

async function ensureCsrfToken() {
  if (cookies['XSRF-TOKEN']) return
  const res = await fetch(`${API_BASE}/public/products`)
  const setCookie = res.headers.getSetCookie ? res.headers.getSetCookie() : res.headers.get('set-cookie')
  updateCookies(setCookie)
}

async function apiRequest(path, options = {}) {
  await ensureCsrfToken()

  const headers = {
    'Content-Type': 'application/json',
    ...(options.headers || {}),
    ...csrfHeader(),
  }

  const cookie = cookieHeader()
  if (cookie) {
    headers['Cookie'] = cookie
  }

  const res = await fetch(`${API_BASE}${path}`, {
    ...options,
    headers,
  })

  const setCookie = res.headers.getSetCookie ? res.headers.getSetCookie() : res.headers.get('set-cookie')
  updateCookies(setCookie)

  return res
}

export async function loginAs(username, password) {
  const res = await apiRequest('/auth/signin', {
    method: 'POST',
    body: JSON.stringify({ username, password }),
  })

  if (!res.ok) {
    throw new Error(`Login as ${username} failed: ${res.status}`)
  }

  return res.json()
}

export const loginAsAdmin = () => loginAs('admin', 'adminPass')

export async function createCategory(name) {
  const res = await apiRequest('/admin/categories', {
    method: 'POST',
    body: JSON.stringify({ categoryName: name }),
  })

  if (!res.ok) {
    throw new Error(`Create category failed: ${res.status}`)
  }

  return res.json()
}

export async function updateCategory(id, name) {
  const res = await apiRequest(`/admin/categories/${id}`, {
    method: 'PUT',
    body: JSON.stringify({ categoryName: name }),
  })

  if (!res.ok) {
    throw new Error(`Update category failed: ${res.status}`)
  }
}

export async function deleteCategory(id) {
  const res = await apiRequest(`/admin/categories/${id}`, {
    method: 'DELETE',
  })

  if (!res.ok) {
    throw new Error(`Delete category failed: ${res.status}`)
  }
}

export async function createProduct(categoryId, product) {
  const res = await apiRequest(`/admin/categories/${categoryId}/product`, {
    method: 'POST',
    body: JSON.stringify(product),
  })

  if (!res.ok) {
    throw new Error(`Create product failed: ${res.status}`)
  }

  return res.json()
}

export async function createCoupon(code, discountPercent) {
  const res = await apiRequest('/admin/coupons', {
    method: 'POST',
    body: JSON.stringify({ code, discountPercent, expiryDate: '2099-12-31', maxUses: 100, active: true }),
  })

  if (!res.ok) {
    throw new Error(`Create coupon failed: ${res.status}`)
  }
}

export async function createAddress(address) {
  const res = await apiRequest('/addresses', {
    method: 'POST',
    body: JSON.stringify(address),
  })

  if (!res.ok) {
    throw new Error(`Create address failed: ${res.status}`)
  }

  return res.json()
}
