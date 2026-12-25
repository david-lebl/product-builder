import { ConfirmDialog, ConfirmDialogHandle } from '@mpb/ui-kit'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it, vi } from 'vitest'

describe('ConfirmDialog', () => {
  it('renders the modal shell only while open, with the typed reason and its error', async () => {
    const dialog = new ConfirmDialogHandle()
    const onConfirm = vi.fn()
    const page = mount(() => <ConfirmDialog handle={dialog} />)
    expect(page.html).not.toContain('mp-modal-backdrop')
    dialog.open({
      title: 'Cancel Order',
      message: 'Provide a reason for cancelling.',
      confirmLabel: 'Confirm',
      cancelLabel: 'Cancel',
      reasonLabel: 'Reason',
      reasonPlaceholder: 'Explain why...',
      reasonRequired: true,
      reasonErrorText: 'Reason is required',
      onConfirm,
    })
    expect(page.html).toContain('mp-modal-backdrop')
    expect(page.html).toContain('Cancel Order')
    expect(page.html).toContain('<textarea')
    const textarea = page.get('textarea')
    await page.fill('textarea', 'Customer requested cancellation')
    expect(page.html).toContain('Customer requested cancellation')
    expect(page.get('textarea')).toBe(textarea) // typing a reason does not re-render the modal
    await page.fill('textarea', '')
    await page.clickText('button', 'Confirm')
    expect(page.html).toContain('Reason is required')
    expect(onConfirm).not.toHaveBeenCalled()
    await page.fill('textarea', ' Duplicate order ')
    expect(page.html).not.toContain('Reason is required')
    await page.clickText('button', 'Confirm')
    expect(onConfirm.mock.calls).toEqual([['Duplicate order']])
    expect(page.html).not.toContain('mp-modal-backdrop')
  })

  it('confirms without a reason when none is asked for', async () => {
    const dialog = new ConfirmDialogHandle()
    const onConfirm = vi.fn()
    const page = mount(() => <ConfirmDialog handle={dialog} />)
    dialog.open({ title: 'T', message: 'M', confirmLabel: 'Do it', cancelLabel: 'No', tone: 'Danger', onConfirm })
    expect(page.find('textarea')).toBeUndefined()
    await page.click('.mp-btn-danger')
    expect(onConfirm.mock.calls).toEqual([[undefined]])
  })
})
