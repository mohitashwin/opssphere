import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, renderHook } from '@testing-library/react'
import { useDebounced } from './useDebounce'

afterEach(() => {
  vi.useRealTimers()
})

describe('useDebounced', () => {
  it('only releases the value after the delay elapses', () => {
    vi.useFakeTimers()
    const { result, rerender } = renderHook(({ value }) => useDebounced(value, 400), {
      initialProps: { value: 'a' },
    })

    expect(result.current).toBe('a')
    rerender({ value: 'ab' })
    expect(result.current).toBe('a') // still the old value

    act(() => vi.advanceTimersByTime(300))
    expect(result.current).toBe('a')

    act(() => vi.advanceTimersByTime(150))
    expect(result.current).toBe('ab')
  })

  it('cancels pending updates when the value changes again', () => {
    vi.useFakeTimers()
    const { result, rerender } = renderHook(({ value }) => useDebounced(value, 400), {
      initialProps: { value: 'x' },
    })

    rerender({ value: 'xy' })
    act(() => vi.advanceTimersByTime(200))
    rerender({ value: 'xyz' })
    act(() => vi.advanceTimersByTime(400))

    // The intermediate 'xy' must never surface; only the settled 'xyz'.
    expect(result.current).toBe('xyz')
  })
})
