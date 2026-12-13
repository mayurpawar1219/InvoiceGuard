import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import App from './App'
import { ApiError } from './services/api'
import * as invoiceApi from './services/invoiceApi'

vi.mock('./services/invoiceApi', () => ({
  getDashboardStats: vi.fn(),
  listInvoices: vi.fn(),
  uploadInvoice: vi.fn(),
  extractInvoice: vi.fn(),
  verifyInvoice: vi.fn(),
  getInvoiceDetail: vi.fn(),
  getInvoiceItems: vi.fn(),
  getInvoiceIssues: vi.fn(),
  getInvoiceAuditLogs: vi.fn(),
  getApprovalReadiness: vi.fn(),
  fetchInvoiceDocumentBlob: vi.fn(),
  resolveIssue: vi.fn(),
  saveCorrections: vi.fn(),
  approveInvoice: vi.fn(),
  rejectInvoice: vi.fn(),
  archiveInvoice: vi.fn(),
}))

const sampleInvoiceDetail = {
  id: 42,
  vendorName: 'Civic Works Ltd',
  normalizedVendorName: 'CIVIC WORKS LTD',
  invoiceNumber: 'INV-42',
  invoiceDate: '2026-12-01',
  dueDate: '2026-12-30',
  currency: 'GBP',
  subtotal: 100.0,
  taxAmount: 20.0,
  grandTotal: 120.0,
  verificationStatus: 'VALIDATION_FAILED',
  reviewStatus: 'REQUIRES_ATTENTION',
  originalFileName: 'civic-42.pdf',
  contentType: 'application/pdf',
  fileSizeBytes: 2048,
  fileSha256: 'a'.repeat(64),
  archived: false,
  archivedAt: null,
  version: 2,
  createdAt: '2026-12-10T10:00:00Z',
  updatedAt: '2026-12-10T10:05:00Z',
  itemCount: 1,
  unresolvedIssueCount: 1,
  unresolvedBlockingIssueCount: 1,
}

describe('InvoiceGuard Frontend Phase 8 Suite', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    window.history.pushState({}, '', '/')
  })

  it('renders dashboard loading state then live stats and attention queue', async () => {
    invoiceApi.getDashboardStats.mockResolvedValue({
      totalInvoices: 12,
      pendingReview: 3,
      approved: 6,
      rejected: 1,
      requiresAttention: 2,
    })
    invoiceApi.listInvoices.mockResolvedValue({
      content: [
        {
          id: 42,
          vendorName: 'Civic Works Ltd',
          invoiceNumber: 'INV-42',
          grandTotal: 120.0,
          currency: 'GBP',
          verificationStatus: 'VALIDATION_FAILED',
          reviewStatus: 'REQUIRES_ATTENTION',
          originalFileName: 'civic-42.pdf',
        },
      ],
    })

    render(<App initialPath="/" />)
    expect(screen.getByRole('status')).toHaveTextContent(/Loading dashboard/i)

    expect(await screen.findByText('12')).toBeInTheDocument()
    expect(screen.getByText('Civic Works Ltd')).toBeInTheDocument()
    expect(screen.getByText('INV-42')).toBeInTheDocument()
  })

  it('displays dashboard error and empty queue states cleanly', async () => {
    invoiceApi.getDashboardStats.mockRejectedValueOnce(new Error('Backend unreachable'))
    invoiceApi.listInvoices.mockResolvedValueOnce({ content: [] })

    render(<App initialPath="/" />)
    expect(await screen.findByRole('alert')).toHaveTextContent('Backend unreachable')

    invoiceApi.getDashboardStats.mockResolvedValueOnce({
      totalInvoices: 0,
      pendingReview: 0,
      approved: 0,
      rejected: 0,
      requiresAttention: 0,
    })
    invoiceApi.listInvoices.mockResolvedValueOnce({ content: [] })

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }))
    expect(await screen.findByText(/No active invoices currently require clerk attention/i)).toBeInTheDocument()
  })

  it('validates files, uploads with progress, handles errors, and triggers extraction + verification', async () => {
    invoiceApi.uploadInvoice.mockResolvedValue({
      id: 99,
      originalFileName: 'water.pdf',
      verificationStatus: 'PENDING_EXTRACTION',
    })
    invoiceApi.extractInvoice.mockResolvedValue({ invoiceId: 99 })
    invoiceApi.verifyInvoice.mockResolvedValue({ invoiceId: 99, verificationStatus: 'VALID' })
    invoiceApi.getInvoiceDetail.mockResolvedValue({ ...sampleInvoiceDetail, id: 99, verificationStatus: 'VALID', reviewStatus: 'PENDING_REVIEW' })
    invoiceApi.getInvoiceItems.mockResolvedValue([])
    invoiceApi.getInvoiceIssues.mockResolvedValue([])
    invoiceApi.getApprovalReadiness.mockResolvedValue({ readyForApproval: true, summary: 'Ready', unverifiedLineItemCount: 0, unverifiedLineItemDetails: [] })
    invoiceApi.getInvoiceAuditLogs.mockResolvedValue([])
    invoiceApi.fetchInvoiceDocumentBlob.mockResolvedValue({ url: 'blob:test', contentType: 'application/pdf' })

    render(<App initialPath="/upload" />)

    const input = screen.getByLabelText('Invoice file input')
    const badFile = new File(['abc'], 'notes.txt', { type: 'text/plain' })
    fireEvent.change(input, { target: { files: [badFile] } })
    expect(await screen.findByRole('alert')).toHaveTextContent(/Unsupported file extension/i)

    const validFile = new File(['%PDF-1.7 test'], 'water.pdf', { type: 'application/pdf' })
    fireEvent.change(input, { target: { files: [validFile] } })
    fireEvent.click(screen.getByRole('button', { name: 'Upload Invoice' }))

    expect(await screen.findByText(/Invoice #99 Uploaded Successfully/i)).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: /Extract with Gemini & Verify/i }))
    await waitFor(() => {
      expect(invoiceApi.extractInvoice).toHaveBeenCalledWith(99)
      expect(invoiceApi.verifyInvoice).toHaveBeenCalledWith(99)
    })
  })

  it('surfaces upload API 409 duplicate error and disables actions on approved invoices', async () => {
    invoiceApi.uploadInvoice.mockRejectedValueOnce(
      new ApiError({ status: 409, errorCode: 'DUPLICATE_DOCUMENT_CONTENT', message: 'Duplicate document SHA-256.' })
    )

    const { unmount } = render(<App initialPath="/upload" />)
    const input = screen.getByLabelText('Invoice file input')
    fireEvent.change(input, { target: { files: [new File(['%PDF-1.7 copy'], 'copy.pdf', { type: 'application/pdf' })] } })
    fireEvent.click(screen.getByRole('button', { name: 'Upload Invoice' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Duplicate document SHA-256.')
    unmount()

    invoiceApi.getInvoiceDetail.mockResolvedValue({ ...sampleInvoiceDetail, verificationStatus: 'VALID', reviewStatus: 'APPROVED' })
    invoiceApi.getInvoiceItems.mockResolvedValue([])
    invoiceApi.getInvoiceIssues.mockResolvedValue([])
    invoiceApi.getApprovalReadiness.mockResolvedValue({
      readyForApproval: false,
      unverifiedLineItemCount: 0,
      unverifiedLineItemDetails: [],
      staleVerificationDetected: false,
      summary: 'Invoice has already been approved.',
    })
    invoiceApi.getInvoiceAuditLogs.mockResolvedValue([])
    invoiceApi.fetchInvoiceDocumentBlob.mockResolvedValue({ url: 'blob:pdf', contentType: 'application/pdf' })

    render(<App initialPath="/invoices/42" />)
    expect(await screen.findByText(/Invoice #42: Civic Works Ltd/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Approve Invoice' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Reject Invoice' })).toBeDisabled()
    expect(screen.getByRole('button', { name: /Re-Extract with AI/i })).toBeDisabled()
  })

  it('renders invoice listing with search, filtering, pagination, and empty state', async () => {
    invoiceApi.listInvoices
      .mockResolvedValueOnce({
        content: [
          {
            id: 42,
            vendorName: 'Civic Works Ltd',
            invoiceNumber: 'INV-42',
            invoiceDate: '2026-12-01',
            grandTotal: 120.0,
            currency: 'GBP',
            verificationStatus: 'VALID',
            reviewStatus: 'PENDING_REVIEW',
            originalFileName: 'civic-42.pdf',
          },
        ],
        page: 0,
        size: 10,
        totalElements: 1,
        totalPages: 1,
        first: true,
        last: true,
      })
      .mockResolvedValueOnce({
        content: [],
        page: 0,
        size: 10,
        totalElements: 0,
        totalPages: 0,
        first: true,
        last: true,
      })

    render(<App initialPath="/invoices" />)
    expect(await screen.findByText('Civic Works Ltd')).toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/Search Vendor/i), { target: { value: 'UnknownVendor' } })
    fireEvent.click(screen.getByRole('button', { name: 'Search' }))

    expect(await screen.findByText(/No invoices match the current criteria/i)).toBeInTheDocument()
    expect(invoiceApi.listInvoices).toHaveBeenLastCalledWith(
      expect.objectContaining({ query: 'UnknownVendor', page: 0 })
    )
  })

  it('handles invoice detail review: corrections, issue resolution, approval, rejection, and error handling', async () => {
    invoiceApi.getInvoiceDetail.mockResolvedValue(sampleInvoiceDetail)
    invoiceApi.getInvoiceItems.mockResolvedValue([
      { id: 1, lineNumber: 1, description: 'Road Works', quantity: 2, unitPrice: 40, lineTotal: 100 },
    ])
    invoiceApi.getInvoiceIssues.mockResolvedValue([
      {
        id: 7,
        fieldName: 'grandTotal',
        issueType: 'ARITHMETIC_MISMATCH',
        severity: 'ERROR',
        message: 'Line 1 total does not equal quantity * unitPrice',
        blocksApproval: true,
        resolved: false,
        createdAt: '2026-12-10T10:02:00Z',
        resolvedAt: null,
      },
    ])
    invoiceApi.getApprovalReadiness.mockResolvedValue({
      readyForApproval: false,
      hasBlockingIssues: true,
      unverifiedLineItemCount: 0,
      unverifiedLineItemDetails: [],
      staleVerificationDetected: false,
      summary: 'Invoice has 1 unresolved blocking verification issue(s).',
    })
    invoiceApi.getInvoiceAuditLogs.mockResolvedValue([
      { id: 1, action: 'UPLOADED', previousValue: null, newValue: 'verificationStatus=PENDING_EXTRACTION', performedBy: 'SYSTEM', occurredAt: '2026-12-10T10:00:00Z' },
    ])
    invoiceApi.fetchInvoiceDocumentBlob.mockResolvedValue({ url: 'blob:pdf', contentType: 'application/pdf' })
    invoiceApi.saveCorrections.mockResolvedValue({
      invoice: { ...sampleInvoiceDetail, verificationStatus: 'VALID', reviewStatus: 'PENDING_REVIEW' },
      items: [],
      verification: { verificationStatus: 'VALID', passedChecks: [{ checkName: 'GRAND_TOTAL_RECONCILIATION', detail: 'Matched' }], failedChecks: [], warnings: [], notVerifiableChecks: [], potentialDuplicates: [] },
    })
    invoiceApi.resolveIssue.mockResolvedValue({ id: 7, resolved: true })
    invoiceApi.approveInvoice.mockRejectedValueOnce(new ApiError({ status: 409, errorCode: 'APPROVAL_BLOCKED', message: 'Blocking issue exists' }))
      .mockResolvedValueOnce({ invoiceId: 42, reviewStatus: 'APPROVED' })
    invoiceApi.rejectInvoice.mockResolvedValue({ invoiceId: 42, reviewStatus: 'REJECTED' })

    render(<App initialPath="/invoices/42" />)
    expect(await screen.findByText(/Invoice #42: Civic Works Ltd/i)).toBeInTheDocument()
    expect(screen.getByText('Append-Only Audit Trail (1)')).toBeInTheDocument()

    // Save field correction
    fireEvent.change(screen.getByLabelText('Vendor Name'), { target: { value: 'Civic Works Updated' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save Corrections' }))
    await waitFor(() => {
      expect(invoiceApi.saveCorrections).toHaveBeenCalledWith(
        '42',
        expect.objectContaining({ vendorName: 'Civic Works Updated', expectedVersion: 2 })
      )
    })

    // Resolve issue
    fireEvent.click(screen.getByRole('button', { name: 'Resolve Issue' }))
    fireEvent.change(screen.getByLabelText('Resolution reason for issue 7'), { target: { value: 'Verified signed PO' } })
    fireEvent.click(screen.getByRole('button', { name: 'Confirm Resolve' }))
    await waitFor(() => {
      expect(invoiceApi.resolveIssue).toHaveBeenCalledWith(
        '42',
        7,
        expect.objectContaining({ reason: 'Verified signed PO' })
      )
    })

    // Approval blocked 409 error feedback + fail-closed override notice, then clean approval succeeds
    fireEvent.click(screen.getByRole('button', { name: 'Approve Invoice' }))
    expect(screen.getByText(/Privileged Supervisor Override is disabled until server-side authentication/i)).toBeInTheDocument()
    expect(screen.queryByLabelText(/Authorized Supervisor Role/i)).not.toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Confirm Approval' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Blocking issue exists')

    fireEvent.click(screen.getByRole('button', { name: 'Confirm Approval' }))
    await waitFor(() =>
      expect(invoiceApi.approveInvoice).toHaveBeenLastCalledWith(
        '42',
        expect.objectContaining({
          overrideBlockingIssues: false,
          approverRole: null,
        })
      )
    )

    // Reject flow requires reason and confirms
    fireEvent.click(screen.getByRole('button', { name: 'Reject Invoice' }))
    fireEvent.change(screen.getByLabelText(/Rejection Reason/i), { target: { value: 'Invalid tax rate' } })
    fireEvent.click(screen.getByRole('button', { name: 'Confirm Rejection' }))
    await waitFor(() => {
      expect(invoiceApi.rejectInvoice).toHaveBeenCalledWith(
        '42',
        expect.objectContaining({ reason: 'Invalid tax rate' })
      )
    })
  })

  it('supports sorting, pagination, network error recovery, line-item edits, PNG preview, verification, and archive with zero console errors', async () => {
    const consoleErrorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    const originalCreateObjectURL = globalThis.URL.createObjectURL
    const originalRevokeObjectURL = globalThis.URL.revokeObjectURL
    globalThis.URL.createObjectURL = vi.fn(() => 'blob:mock-png-url')
    globalThis.URL.revokeObjectURL = vi.fn()

    try {
      // Page 1 initial load fails with NETWORK_ERROR, then Retry loads page 1 of 2
      invoiceApi.listInvoices
        .mockRejectedValueOnce(
          new ApiError({
            status: 0,
            errorCode: 'NETWORK_ERROR',
            message: 'Unable to reach server. Please check backend connectivity.',
          })
        )
        .mockResolvedValue({
          content: [sampleInvoiceDetail],
          page: 0,
          size: 10,
          totalElements: 12,
          totalPages: 2,
          first: true,
          last: false,
        })

      window.history.pushState({}, '', '/invoices')
      render(<App />)

      expect(await screen.findByText(/Unable to reach server/i)).toBeInTheDocument()
      fireEvent.click(screen.getByRole('button', { name: 'Retry' }))

      await waitFor(() => expect(screen.getByText('Page 1 of 2 · 12 invoice(s)')).toBeInTheDocument())

      fireEvent.change(screen.getByLabelText('Sort By'), { target: { value: 'grandTotal:DESC' } })
      await waitFor(() => {
        expect(invoiceApi.listInvoices).toHaveBeenCalledWith(
          expect.objectContaining({ sortBy: 'grandTotal', direction: 'DESC', page: 0 })
        )
      })

      fireEvent.click(screen.getByRole('button', { name: 'Next' }))
      await waitFor(() => {
        expect(invoiceApi.listInvoices).toHaveBeenCalledWith(expect.objectContaining({ page: 1 }))
      })

      // Switch to invoice detail for PNG image + line-item edit + verify + archive
      invoiceApi.getInvoiceDetail.mockResolvedValue({
        ...sampleInvoiceDetail,
        contentType: 'image/png',
        originalFileName: 'scan.png',
        reviewStatus: 'PENDING_REVIEW',
        verificationStatus: 'POTENTIAL_DUPLICATE',
      })
      invoiceApi.getInvoiceItems.mockResolvedValue([
        {
          id: 1,
          lineNumber: 1,
          description: 'Road signs',
          quantity: '2.0000',
          unitPrice: '50.0000',
          lineTotal: '100.00',
        },
      ])
      invoiceApi.getInvoiceIssues.mockResolvedValue([])
      invoiceApi.getInvoiceAuditLogs.mockResolvedValue([])
      invoiceApi.getApprovalReadiness.mockResolvedValue({
        readyForApproval: false,
        summary: 'Potential duplicate detected.',
        unverifiedLineItemCount: 0,
        unverifiedLineItemDetails: [],
      })
      invoiceApi.fetchInvoiceDocumentBlob.mockResolvedValue({
        url: 'blob:mock-png-url',
        contentType: 'image/png',
      })
      invoiceApi.saveCorrections.mockResolvedValue({ ...sampleInvoiceDetail })
      invoiceApi.verifyInvoice.mockResolvedValue({
        verificationStatus: 'POTENTIAL_DUPLICATE',
        reviewStatus: 'REQUIRES_ATTENTION',
        passedChecks: [],
        failedChecks: [],
        notVerifiableChecks: [],
        warnings: [],
        potentialDuplicates: [
          {
            invoiceId: 11,
            originalFileName: 'prior.pdf',
            vendorName: 'Acme Supplies Ltd',
            invoiceNumber: 'INV-2026-001',
          },
        ],
      })
      invoiceApi.archiveInvoice.mockResolvedValue({ ...sampleInvoiceDetail, archived: true })

      fireEvent.click(screen.getByRole('button', { name: 'Review' }))

      const img = await screen.findByAltText('Uploaded invoice scan.png')
      expect(img).toHaveAttribute('src', 'blob:mock-png-url')

      fireEvent.click(screen.getByRole('button', { name: '+ Add Line' }))
      fireEvent.change(screen.getByLabelText('Line 2 description'), { target: { value: 'Bolts pack' } })
      fireEvent.change(screen.getByLabelText('Line 2 quantity'), { target: { value: '5' } })
      fireEvent.change(screen.getByLabelText('Line 2 unit price'), { target: { value: '2.00' } })
      fireEvent.change(screen.getByLabelText('Line 2 line total'), { target: { value: '10.00' } })
      fireEvent.click(screen.getByRole('button', { name: 'Save Corrections' }))

      await waitFor(() => {
        expect(invoiceApi.saveCorrections).toHaveBeenCalledWith(
          '42',
          expect.objectContaining({
            lineItems: expect.arrayContaining([
              expect.objectContaining({
                lineNumber: 2,
                description: 'Bolts pack',
                quantity: 5,
                unitPrice: 2,
                lineTotal: 10,
              }),
            ]),
          })
        )
      })

      fireEvent.click(screen.getByRole('button', { name: 'Run Java Verification' }))
      expect(await screen.findByText('Potential Duplicate Matches Detected:')).toBeInTheDocument()
      expect(screen.getByText(/Invoice #11 \(prior.pdf\)/)).toBeInTheDocument()

      fireEvent.click(screen.getByRole('button', { name: 'Archive' }))
      fireEvent.click(screen.getByRole('button', { name: 'Confirm Archive' }))
      await waitFor(() => {
        expect(invoiceApi.archiveInvoice).toHaveBeenCalledWith('42')
      })

      expect(consoleErrorSpy).not.toHaveBeenCalled()
    } finally {
      consoleErrorSpy.mockRestore()
      globalThis.URL.createObjectURL = originalCreateObjectURL
      globalThis.URL.revokeObjectURL = originalRevokeObjectURL
    }
  })
})