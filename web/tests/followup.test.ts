import { expect, test } from 'vitest'
import { localDateTime } from '../src/followup'

test('shows the original time zone across date boundaries', () => {
  expect(localDateTime('2026-12-10T17:30:00Z', 'Asia/Shanghai')).toBe('2026-12-11T01:30')
  expect(localDateTime('2026-12-10T17:30:00Z', 'America/New_York')).toBe('2026-12-10T12:30')
})

test('uses the correct daylight saving offset for the scheduled date', () => {
  expect(localDateTime('2026-07-15T04:00:00Z', 'America/New_York')).toBe('2026-07-15T00:00')
})
