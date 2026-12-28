import { describe, it, expect } from 'vitest'
import { toOrigin } from '../../utils/backendUrl'

describe('toOrigin', () => {
  it.each([
    [undefined, 'http://localhost:8080'],
    ['', ''],
    ['/', ''],
    ['/api', ''],
    ['/api/', ''],
    ['https://shop.example.com', 'https://shop.example.com'],
    ['https://shop.example.com/', 'https://shop.example.com'],
    ['https://shop.example.com/api', 'https://shop.example.com'],
  ])('%s -> %s', (configured, origin) => {
    expect(toOrigin(configured)).toBe(origin)
  })
})
