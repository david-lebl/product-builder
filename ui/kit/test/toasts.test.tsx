import { ToastState, Toasts } from '@mpb/ui-kit'
import { mount } from '@mpb/ui-testkit'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

describe('ToastState', () => {
  beforeEach(() => void vi.useFakeTimers())
  afterEach(() => void vi.useRealTimers())

  it('dismisses itself after the configured timeout', () => {
    const toast = new ToastState(80)
    toast.show('Saved')
    expect(toast.message()).toBe('Saved')
    vi.advanceTimersByTime(160)
    expect(toast.message()).toBeUndefined()
  })

  it('restarts the timeout when a new message replaces the current one', () => {
    const toast = new ToastState(120)
    toast.show('First')
    vi.advanceTimersByTime(70)
    toast.show('Second')
    vi.advanceTimersByTime(80)
    expect(toast.message()).toBe('Second')
    vi.advanceTimersByTime(100)
    expect(toast.message()).toBeUndefined()
  })

  it('dismisses at once on manual dismiss without affecting a later toast', () => {
    const toast = new ToastState(100)
    toast.show('First')
    toast.dismiss()
    expect(toast.message()).toBeUndefined()
    vi.advanceTimersByTime(40)
    toast.show('Second')
    vi.advanceTimersByTime(80)
    expect(toast.message()).toBe('Second')
    vi.advanceTimersByTime(80)
    expect(toast.message()).toBeUndefined()
  })

  it('renders the message with a dismiss button', async () => {
    const toast = new ToastState()
    const page = mount(() => <Toasts state={toast} dismissLabel="Zavřít" />)
    expect(page.html).not.toContain('mp-toast')
    toast.show('Uloženo')
    expect(page.get('.mp-toast').textContent).toBe('Uloženo')
    vi.useRealTimers()
    await page.click('button[aria-label="Zavřít"]')
    expect(page.find('.mp-toast')).toBeUndefined()
  })
})
