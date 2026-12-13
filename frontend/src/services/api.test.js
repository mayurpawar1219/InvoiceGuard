import { AxiosError } from 'axios'
import { describe, expect, it, vi } from 'vitest'
import apiClient, { ApiError, normalizeApiError } from './api'
import {
  approveInvoice,
  archiveInvoice,
  extractInvoice,
  getApprovalReadiness,
  getDashboardStats,
  listInvoices,
  rejectInvoice,
  resolveIssue,
  saveCorrections,
  verifyInvoice,
} from './invoiceApi'

describe('Phase 9 Axios API client & endpoint mapping', () => {
  it('uses /api default baseURL matching backend Spring MVC routes', () => {
    expect(apiClient.defaults.baseURL).toBe('/api')
  })

  it.each([
    [400, 'VALIDATION_ERROR'],
    [403, 'OVERRIDE_NOT_AUTHORIZED'],
    [404, 'RESOURCE_NOT_FOUND'],
    [409, 'APPROVAL_BLOCKED'],
    [413, 'FILE_TOO_LARGE'],
    [429, 'AI_RATE_LIMITED'],
    [503, 'AI_EXTRACTION_BUSY'],
    [504, 'AI_EXTRACTION_TIMEOUT'],
  ])('normalizes HTTP %i (%s) server errors into ApiError', (status, errorCode) => {
    const axiosErr = new AxiosError(
      'Request failed',
      'ERR_BAD_RESPONSE',
      {},
      {},
      { status, data: { errorCode, message: `Server reported ${errorCode}`, details: ['detail-1'] } }
    )

    const normalized = normalizeApiError(axiosErr)
    expect(normalized).toBeInstanceOf(ApiError)
    expect(normalized.status).toBe(status)
    expect(normalized.errorCode).toBe(errorCode)
    expect(normalized.message).toBe(`Server reported ${errorCode}`)
    expect(normalized.details).toEqual(['detail-1'])
  })

  it('normalizes network disconnection when response is absent', () => {
    const axiosErr = new AxiosError('Network Error', 'ERR_NETWORK', {}, {})
    const normalized = normalizeApiError(axiosErr)
    expect(normalized.status).toBe(0)
    expect(normalized.errorCode).toBe('NETWORK_ERROR')
  })

  it('maps invoiceApi service methods to exact backend endpoints', async () => {
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValue({ data: {} })
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValue({ data: {} })
    const putSpy = vi.spyOn(apiClient, 'put').mockResolvedValue({ data: {} })
    const patchSpy = vi.spyOn(apiClient, 'patch').mockResolvedValue({ data: {} })

    await getDashboardStats()
    await listInvoices({ page: 0, query: 'Acme', reviewStatus: '' })
    await extractInvoice(12)
    await verifyInvoice(12)
    await getApprovalReadiness(12)
    await resolveIssue(12, 3, { reason: 'Verified' })
    await saveCorrections(12, { vendorName: 'Acme' })
    await approveInvoice(12, { performedBy: 'Clerk' })
    await rejectInvoice(12, { reason: 'Invalid' })
    await archiveInvoice(12)

    expect(getSpy).toHaveBeenCalledWith('/invoices/stats')
    expect(getSpy).toHaveBeenCalledWith('/invoices', { params: { page: 0, query: 'Acme' } })
    expect(postSpy).toHaveBeenCalledWith('/invoices/12/extract')
    expect(postSpy).toHaveBeenCalledWith('/invoices/12/verify')
    expect(getSpy).toHaveBeenCalledWith('/invoices/12/approval-readiness')
    expect(postSpy).toHaveBeenCalledWith('/invoices/12/issues/3/resolve', { reason: 'Verified' })
    expect(putSpy).toHaveBeenCalledWith('/invoices/12/corrections', { vendorName: 'Acme' })
    expect(postSpy).toHaveBeenCalledWith('/invoices/12/approve', { performedBy: 'Clerk' })
    expect(postSpy).toHaveBeenCalledWith('/invoices/12/reject', { reason: 'Invalid' })
    expect(patchSpy).toHaveBeenCalledWith('/invoices/12/archive')

    vi.restoreAllMocks()
  })
})