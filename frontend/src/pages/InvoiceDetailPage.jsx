import { useCallback, useEffect, useMemo, useState } from 'react'
import { StatusBadge, formatMoney, formatTimestamp } from '../components/StatusBadge'
import {
  approveInvoice,
  archiveInvoice,
  extractInvoice,
  fetchInvoiceDocumentBlob,
  getApprovalReadiness,
  getInvoiceAuditLogs,
  getInvoiceDetail,
  getInvoiceIssues,
  getInvoiceItems,
  rejectInvoice,
  resolveIssue,
  saveCorrections,
  verifyInvoice,
} from '../services/invoiceApi'

function buildFormState(detail, items) {
  return {
    vendorName: detail.vendorName ?? '',
    invoiceNumber: detail.invoiceNumber ?? '',
    invoiceDate: detail.invoiceDate ?? '',
    dueDate: detail.dueDate ?? '',
    currency: detail.currency ?? '',
    subtotal: detail.subtotal ?? '',
    taxAmount: detail.taxAmount ?? '',
    grandTotal: detail.grandTotal ?? '',
    correctionReason: '',
    performedBy: 'ACCOUNTS_CLERK',
    lineItems: (items || []).map((item) => ({
      lineNumber: item.lineNumber,
      description: item.description ?? '',
      quantity: item.quantity ?? '',
      unitPrice: item.unitPrice ?? '',
      lineTotal: item.lineTotal ?? '',
    })),
  }
}

export function InvoiceDetailPage({ invoiceId, onNavigate }) {
  const [invoice, setInvoice] = useState(null)
  const [items, setItems] = useState([])
  const [issues, setIssues] = useState([])
  const [readiness, setReadiness] = useState(null)
  const [auditLogs, setAuditLogs] = useState([])
  const [verificationResult, setVerificationResult] = useState(null)

  const [documentPreview, setDocumentPreview] = useState({ url: null, contentType: '' })
  const [docError, setDocError] = useState(null)

  const [form, setForm] = useState(null)
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState(null)
  const [actionBusy, setActionBusy] = useState('')
  const [feedback, setFeedback] = useState(null)

  const [resolvingIssueId, setResolvingIssueId] = useState(null)
  const [resolveReason, setResolveReason] = useState('')

  const [activeDecisionPanel, setActiveDecisionPanel] = useState(null) // 'approve' | 'reject' | 'archive' | null
  const [rejectReason, setRejectReason] = useState('')
  const [actorName, setActorName] = useState('ACCOUNTS_CLERK')

  const loadAll = useCallback(async () => {
    setLoading(true)
    setLoadError(null)
    try {
      const [detailData, itemsData, issuesData, readinessData, auditData] = await Promise.all([
        getInvoiceDetail(invoiceId),
        getInvoiceItems(invoiceId),
        getInvoiceIssues(invoiceId),
        getApprovalReadiness(invoiceId),
        getInvoiceAuditLogs(invoiceId),
      ])
      setInvoice(detailData)
      setItems(itemsData)
      setIssues(issuesData)
      setReadiness(readinessData)
      setAuditLogs(auditData)
      setForm(buildFormState(detailData, itemsData))
    } catch (err) {
      setLoadError(err.message || `Unable to load invoice #${invoiceId}.`)
    } finally {
      setLoading(false)
    }
  }, [invoiceId])

  useEffect(() => {
    loadAll()
  }, [loadAll])

  useEffect(() => {
    let active = true
    let createdUrl = null
    setDocError(null)

    fetchInvoiceDocumentBlob(invoiceId)
      .then((res) => {
        createdUrl = res.url
        if (active) {
          setDocumentPreview(res)
        } else if (typeof URL.revokeObjectURL === 'function') {
          URL.revokeObjectURL(res.url)
        }
      })
      .catch(() => {
        if (active) {
          setDocError('Document preview unavailable.')
        }
      })

    return () => {
      active = false
      if (createdUrl && typeof URL.revokeObjectURL === 'function') {
        URL.revokeObjectURL(createdUrl)
      }
    }
  }, [invoiceId])

  const flaggedFields = useMemo(() => {
    const map = new Map()
    issues
      .filter((issue) => !issue.resolved && issue.fieldName)
      .forEach((issue) => {
        const list = map.get(issue.fieldName) || []
        list.push(issue)
        map.set(issue.fieldName, list)
      })
    return map
  }, [issues])

  if (loading) {
    return (
      <div role="status" className="rounded-xl border border-slate-200 bg-white p-10 text-center text-sm text-slate-600">
        Loading invoice #{invoiceId} details, verification checks, and audit history...
      </div>
    )
  }

  if (loadError) {
    return (
      <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-sm text-rose-900">
        <p className="font-semibold">Unable to load invoice #{invoiceId}</p>
        <p className="mt-1">{loadError}</p>
        <div className="mt-4 flex gap-3">
          <button
            type="button"
            onClick={loadAll}
            className="rounded-md border border-rose-300 bg-white px-3 py-1.5 text-xs font-medium text-rose-800 hover:bg-rose-100"
          >
            Retry
          </button>
          <button
            type="button"
            onClick={() => onNavigate('/invoices')}
            className="rounded-md bg-slate-900 px-3 py-1.5 text-xs font-medium text-white"
          >
            Back to Invoices
          </button>
        </div>
      </div>
    )
  }

  const isArchived = Boolean(invoice.archived)
  const isApproved = invoice.reviewStatus === 'APPROVED'
  const isRejected = invoice.reviewStatus === 'REJECTED'
  const isReadOnlyReview = isArchived || isApproved || isRejected
  const hasExtractedData =
    invoice.verificationStatus !== 'PENDING_EXTRACTION' && invoice.verificationStatus !== 'EXTRACTION_FAILED'

  const runAction = async (label, fn, onSuccessMessage) => {
    if (actionBusy) return
    setActionBusy(label)
    setFeedback(null)
    try {
      const result = await fn()
      await loadAll()
      setFeedback({ type: 'success', text: onSuccessMessage })
      return result
    } catch (err) {
      setFeedback({
        type: 'error',
        text: err.details?.length ? `${err.message} (${err.details.join('; ')})` : err.message,
      })
      return null
    } finally {
      setActionBusy('')
    }
  }

  const handleExtract = () =>
    runAction('Extracting invoice...', () => extractInvoice(invoiceId), 'Gemini extraction completed. Please review and run verification.')

  const handleVerify = async () => {
    const res = await runAction(
      'Running Java verification...',
      () => verifyInvoice(invoiceId),
      'Independent Java verification completed.'
    )
    if (res) {
      setVerificationResult(res)
    }
  }

  const handleSaveCorrections = async (e) => {
    e.preventDefault()
    if (!form || isReadOnlyReview || actionBusy) return
    const payload = {
      expectedVersion: invoice.version,
      vendorName: form.vendorName.trim() || null,
      invoiceNumber: form.invoiceNumber.trim() || null,
      invoiceDate: form.invoiceDate || null,
      dueDate: form.dueDate || null,
      currency: form.currency.trim() ? form.currency.trim().toUpperCase() : null,
      subtotal: form.subtotal === '' ? null : Number(form.subtotal),
      taxAmount: form.taxAmount === '' ? null : Number(form.taxAmount),
      grandTotal: form.grandTotal === '' ? null : Number(form.grandTotal),
      lineItems: form.lineItems.map((line, idx) => ({
        lineNumber: Number(line.lineNumber) || idx + 1,
        description: line.description.trim() || null,
        quantity: line.quantity === '' ? null : Number(line.quantity),
        unitPrice: line.unitPrice === '' ? null : Number(line.unitPrice),
        lineTotal: line.lineTotal === '' ? null : Number(line.lineTotal),
      })),
      correctionReason: form.correctionReason.trim() || null,
      performedBy: form.performedBy.trim() || 'ACCOUNTS_CLERK',
    }
    const res = await runAction(
      'Saving corrections & re-verifying...',
      () => saveCorrections(invoiceId, payload),
      'Corrections saved and Java verification recalculated.'
    )
    if (res?.verification) {
      setVerificationResult(res.verification)
    }
  }

  const handleResolveIssueSubmit = async (issueId) => {
    if (!resolveReason.trim() || actionBusy) return
    const ok = await runAction(
      'Resolving issue...',
      () =>
        resolveIssue(invoiceId, issueId, {
          expectedVersion: invoice.version,
          reason: resolveReason.trim(),
          performedBy: actorName.trim() || 'ACCOUNTS_CLERK',
        }),
      `Issue #${issueId} marked resolved and logged to audit trail.`
    )
    if (ok) {
      setResolvingIssueId(null)
      setResolveReason('')
    }
  }

  const handleApproveSubmit = async (e) => {
    e.preventDefault()
    if (actionBusy) return
    const payload = {
      expectedVersion: invoice.version,
      overrideBlockingIssues: false,
      overrideJustification: null,
      approverRole: null,
      performedBy: actorName.trim() || 'ACCOUNTS_CLERK',
    }
    const res = await runAction(
      'Submitting approval...',
      () => approveInvoice(invoiceId, payload),
      'Invoice approved after transactional backend verification.'
    )
    if (res) {
      setActiveDecisionPanel(null)
    }
  }

  const handleRejectSubmit = async (e) => {
    e.preventDefault()
    if (!rejectReason.trim() || actionBusy) return
    const res = await runAction(
      'Submitting rejection...',
      () =>
        rejectInvoice(invoiceId, {
          expectedVersion: invoice.version,
          reason: rejectReason.trim(),
          performedBy: actorName.trim() || 'ACCOUNTS_CLERK',
        }),
      'Invoice rejected and recorded in audit log.'
    )
    if (res) {
      setActiveDecisionPanel(null)
      setRejectReason('')
    }
  }

  const handleArchiveSubmit = async () => {
    const res = await runAction(
      'Archiving invoice...',
      () => archiveInvoice(invoiceId),
      'Invoice archived and active document hash released.'
    )
    if (res) {
      setActiveDecisionPanel(null)
    }
  }

  const fieldHighlightClass = (fieldName, value) => {
    const openIssues = flaggedFields.get(fieldName)
    if (openIssues && openIssues.length > 0) {
      return 'border-rose-400 bg-rose-50/40 ring-1 ring-rose-300'
    }
    if (value === '' || value === null || value === undefined) {
      return 'border-amber-400 bg-amber-50/40'
    }
    return 'border-slate-300 bg-white'
  }

  const updateLineItem = (index, key, value) => {
    setForm((prev) => ({
      ...prev,
      lineItems: prev.lineItems.map((line, i) => (i === index ? { ...line, [key]: value } : line)),
    }))
  }

  const addLineItem = () => {
    setForm((prev) => ({
      ...prev,
      lineItems: [
        ...prev.lineItems,
        {
          lineNumber: prev.lineItems.length + 1,
          description: '',
          quantity: '',
          unitPrice: '',
          lineTotal: '',
        },
      ],
    }))
  }

  const removeLineItem = (index) => {
    setForm((prev) => ({
      ...prev,
      lineItems: prev.lineItems
        .filter((_, i) => i !== index)
        .map((item, idx) => ({ ...item, lineNumber: idx + 1 })),
    }))
  }

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <button
            type="button"
            onClick={() => onNavigate('/invoices')}
            className="text-xs font-medium text-slate-500 hover:text-slate-900"
          >
            ← Back to Supplier Invoices
          </button>
          <div className="mt-1 flex flex-wrap items-center gap-3">
            <h1 className="text-2xl font-semibold tracking-tight text-slate-900">
              Invoice #{invoice.id}: {invoice.vendorName || invoice.originalFileName}
            </h1>
            <StatusBadge value={invoice.verificationStatus} variant="verification" />
            <StatusBadge value={invoice.reviewStatus} variant="review" />
            {isArchived && (
              <span className="rounded-md border border-slate-300 bg-slate-200 px-2 py-0.5 text-xs font-medium text-slate-700">
                Archived
              </span>
            )}
          </div>
          <p className="mt-1 text-xs text-slate-500">
            Original file: {invoice.originalFileName} · Uploaded {formatTimestamp(invoice.createdAt)} · Version {invoice.version}
          </p>
        </div>

        {/* Action toolbar */}
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            disabled={isReadOnlyReview || Boolean(actionBusy)}
            onClick={handleExtract}
            className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-45"
          >
            {hasExtractedData ? 'Re-Extract with AI' : 'Extract with AI'}
          </button>
          <button
            type="button"
            disabled={isReadOnlyReview || Boolean(actionBusy)}
            onClick={handleVerify}
            className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-45"
          >
            Run Java Verification
          </button>
          <button
            type="button"
            disabled={isReadOnlyReview || !hasExtractedData || Boolean(actionBusy)}
            onClick={() => {
              setActiveDecisionPanel((prev) => (prev === 'approve' ? null : 'approve'))
            }}
            className="rounded-lg bg-emerald-700 px-3 py-2 text-xs font-medium text-white hover:bg-emerald-800 disabled:cursor-not-allowed disabled:opacity-45"
          >
            Approve Invoice
          </button>
          <button
            type="button"
            disabled={isReadOnlyReview || Boolean(actionBusy)}
            onClick={() => setActiveDecisionPanel((prev) => (prev === 'reject' ? null : 'reject'))}
            className="rounded-lg bg-rose-700 px-3 py-2 text-xs font-medium text-white hover:bg-rose-800 disabled:cursor-not-allowed disabled:opacity-45"
          >
            Reject Invoice
          </button>
          <button
            type="button"
            disabled={isArchived || Boolean(actionBusy)}
            onClick={() => setActiveDecisionPanel((prev) => (prev === 'archive' ? null : 'archive'))}
            className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs font-medium text-slate-600 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-45"
          >
            Archive
          </button>
        </div>
      </div>

      {/* Feedback Banner */}
      {actionBusy && (
        <div role="status" className="rounded-lg border border-sky-200 bg-sky-50 px-4 py-3 text-sm text-sky-900">
          {actionBusy}
        </div>
      )}

      {feedback && (
        <div
          role={feedback.type === 'error' ? 'alert' : 'status'}
          className={`rounded-lg border px-4 py-3 text-sm ${
            feedback.type === 'error'
              ? 'border-rose-200 bg-rose-50 text-rose-900'
              : 'border-emerald-200 bg-emerald-50 text-emerald-900'
          }`}
        >
          {feedback.text}
        </div>
      )}

      {/* Confirmation Panels */}
      {activeDecisionPanel === 'approve' && (
        <form
          onSubmit={handleApproveSubmit}
          aria-label="Approve invoice confirmation"
          className="rounded-xl border border-emerald-300 bg-emerald-50/70 p-5 space-y-4"
        >
          <div className="flex items-start justify-between gap-4">
            <div>
              <h2 className="text-base font-semibold text-emerald-950">Confirm Invoice Approval</h2>
              <p className="text-xs text-emerald-900">
                Backend verification and active duplicate checks execute inside the approval transaction. No payment is scheduled automatically.
              </p>
            </div>
            <button
              type="button"
              onClick={() => setActiveDecisionPanel(null)}
              className="text-xs font-medium text-slate-600 hover:text-slate-900"
            >
              Cancel
            </button>
          </div>

          <div className="space-y-3">
            <div>
              <label htmlFor="approve-actor" className="block text-xs font-medium text-slate-700">
                Reviewer Label (Unverified Client Input)
              </label>
              <input
                id="approve-actor"
                type="text"
                value={actorName}
                onChange={(e) => setActorName(e.target.value)}
                className="mt-1 w-full rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm sm:max-w-sm"
              />
            </div>

            {(readiness?.hasBlockingIssues || invoice.verificationStatus !== 'VALID') && (
              <div
                role="note"
                className="rounded-lg border border-amber-300 bg-amber-50 p-3 text-xs text-amber-950"
              >
                Privileged Supervisor Override is disabled until server-side authentication and supervisor RBAC are implemented (fail-closed policy). Resolve blocking issues or save corrected financial values before approving.
              </div>
            )}
          </div>

          <div className="flex justify-end gap-3">
            <button
              type="button"
              onClick={() => setActiveDecisionPanel(null)}
              className="rounded-md border border-slate-300 bg-white px-4 py-1.5 text-xs font-medium text-slate-700"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={Boolean(actionBusy)}
              className="rounded-md bg-emerald-700 px-4 py-1.5 text-xs font-medium text-white hover:bg-emerald-800 disabled:opacity-50"
            >
              Confirm Approval
            </button>
          </div>
        </form>
      )}

      {activeDecisionPanel === 'reject' && (
        <form
          onSubmit={handleRejectSubmit}
          aria-label="Reject invoice confirmation"
          className="rounded-xl border border-rose-300 bg-rose-50 p-5 space-y-4"
        >
          <h2 className="text-base font-semibold text-rose-950">Confirm Invoice Rejection</h2>
          <p className="text-xs text-rose-900">
            Rejected invoices remain archived for audit traceability and cannot be re-verified or approved later.
          </p>
          <div className="grid gap-4 sm:grid-cols-2">
            <div>
              <label htmlFor="reject-actor" className="block text-xs font-medium text-rose-950">
                Reviewer Name
              </label>
              <input
                id="reject-actor"
                type="text"
                value={actorName}
                onChange={(e) => setActorName(e.target.value)}
                className="mt-1 w-full rounded-md border border-rose-300 bg-white px-3 py-1.5 text-sm"
              />
            </div>
            <div>
              <label htmlFor="reject-reason" className="block text-xs font-medium text-rose-950">
                Rejection Reason *
              </label>
              <input
                id="reject-reason"
                type="text"
                required
                value={rejectReason}
                onChange={(e) => setRejectReason(e.target.value)}
                placeholder="e.g. Duplicate submission or unauthorized purchase"
                className="mt-1 w-full rounded-md border border-rose-300 bg-white px-3 py-1.5 text-sm"
              />
            </div>
          </div>
          <div className="flex justify-end gap-3">
            <button
              type="button"
              onClick={() => setActiveDecisionPanel(null)}
              className="rounded-md border border-slate-300 bg-white px-4 py-1.5 text-xs font-medium text-slate-700"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={!rejectReason.trim() || Boolean(actionBusy)}
              className="rounded-md bg-rose-700 px-4 py-1.5 text-xs font-medium text-white hover:bg-rose-800 disabled:opacity-50"
            >
              Confirm Rejection
            </button>
          </div>
        </form>
      )}

      {activeDecisionPanel === 'archive' && (
        <div
          role="region"
          aria-label="Archive confirmation"
          className="rounded-xl border border-slate-300 bg-slate-100 p-5 flex flex-wrap items-center justify-between gap-4"
        >
          <p className="text-sm text-slate-800">
            Soft-archiving preserves audit history and releases the SHA-256 document hash so the file may be re-uploaded if needed.
          </p>
          <div className="flex gap-2">
            <button
              type="button"
              onClick={() => setActiveDecisionPanel(null)}
              className="rounded-md border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700"
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={handleArchiveSubmit}
              className="rounded-md bg-slate-900 px-3 py-1.5 text-xs font-medium text-white"
            >
              Confirm Archive
            </button>
          </div>
        </div>
      )}

      {/* Main Split Grid */}
      <div className="grid gap-6 lg:grid-cols-12">
        {/* Left Column: Document Preview, Readiness & Audit Trail */}
        <div className="space-y-6 lg:col-span-5">
          {/* Approval Readiness */}
          {readiness && (
            <section
              aria-label="Approval readiness"
              className={`rounded-xl border p-5 space-y-3 ${
                readiness.readyForApproval
                  ? 'border-emerald-200 bg-emerald-50/70'
                  : 'border-amber-300 bg-amber-50/70'
              }`}
            >
              <div className="flex items-center justify-between gap-2">
                <h2 className="text-sm font-semibold text-slate-900">Approval Readiness</h2>
                <span
                  className={`rounded-full px-2.5 py-0.5 text-xs font-semibold ${
                    readiness.readyForApproval
                      ? 'bg-emerald-700 text-white'
                      : 'bg-amber-800 text-white'
                  }`}
                >
                  {readiness.readyForApproval ? 'Ready for Approval' : 'Not Ready'}
                </span>
              </div>
              <p className="text-xs leading-5 text-slate-700">{readiness.summary}</p>
              {readiness.staleVerificationDetected && (
                <p className="rounded-md border border-rose-300 bg-rose-50 px-3 py-2 text-xs font-medium text-rose-900">
                  Stale verification warning: a newly uploaded active duplicate candidate was detected. Re-run Java verification.
                </p>
              )}
              {readiness.unverifiedLineItemCount > 0 && (
                <div className="rounded-md border border-amber-200 bg-white/80 p-3 text-xs text-amber-950">
                  <p className="font-semibold">
                    Unverified Line Items ({readiness.unverifiedLineItemCount}):
                  </p>
                  <ul className="mt-1 list-disc pl-4 space-y-0.5">
                    {readiness.unverifiedLineItemDetails.map((detail, i) => (
                      <li key={i}>{detail}</li>
                    ))}
                  </ul>
                </div>
              )}
            </section>
          )}

          {/* Document Preview */}
          <section className="rounded-xl border border-slate-200 bg-white shadow-xs overflow-hidden">
            <div className="flex items-center justify-between border-b border-slate-200 px-4 py-3">
              <h2 className="text-sm font-semibold text-slate-900">Original Document</h2>
              {documentPreview.url && (
                <a
                  href={documentPreview.url}
                  download={invoice.originalFileName}
                  className="text-xs font-medium text-slate-700 underline hover:text-slate-900"
                >
                  Download
                </a>
              )}
            </div>
            <div className="bg-slate-100 p-3">
              {docError && <p className="py-12 text-center text-xs text-slate-500">{docError}</p>}
              {!docError && documentPreview.url && documentPreview.contentType.includes('pdf') && (
                <iframe
                  title={`Document preview for invoice ${invoice.id}`}
                  src={documentPreview.url}
                  className="h-[440px] w-full rounded border border-slate-200 bg-white"
                />
              )}
              {!docError && documentPreview.url && !documentPreview.contentType.includes('pdf') && (
                <img
                  src={documentPreview.url}
                  alt={`Uploaded invoice ${invoice.originalFileName}`}
                  className="max-h-[440px] w-full rounded object-contain bg-white"
                />
              )}
            </div>
          </section>

          {/* Audit History */}
          <section aria-label="Audit history" className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-3">
            <h2 className="text-sm font-semibold text-slate-900">Append-Only Audit Trail ({auditLogs.length})</h2>
            {auditLogs.length === 0 ? (
              <p className="text-xs text-slate-500">No audit entries recorded yet.</p>
            ) : (
              <ol className="space-y-3 max-h-80 overflow-y-auto pr-1">
                {auditLogs.map((log) => (
                  <li key={log.id} className="rounded-lg border border-slate-200 bg-slate-50 p-3 text-xs">
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-semibold text-slate-900">{log.action}</span>
                      <span className="text-slate-500">{formatTimestamp(log.occurredAt)}</span>
                    </div>
                    <p className="mt-1 text-slate-600">Actor: {log.performedBy}</p>
                    {log.previousValue && <p className="mt-1 break-all text-slate-500">Prev: {log.previousValue}</p>}
                    {log.newValue && <p className="mt-0.5 break-all text-slate-700">New: {log.newValue}</p>}
                  </li>
                ))}
              </ol>
            )}
          </section>
        </div>

        {/* Right Column: Extracted Fields Editor, Line Items, Verification Checks & Issues */}
        <div className="space-y-6 lg:col-span-7">
          {/* Header & Line-Item Correction Form */}
          {form && (
            <form
              onSubmit={handleSaveCorrections}
              aria-label="Invoice fields and corrections"
              className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-5"
            >
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-200 pb-3">
                <div>
                  <h2 className="text-base font-semibold text-slate-900">Extracted Data &amp; Clerk Corrections</h2>
                  <p className="text-xs text-slate-500">
                    Highlighted fields are missing or flagged. Saving corrections updates normalized identity and re-runs Java verification.
                  </p>
                </div>
                <span className="text-xs font-medium text-slate-700">
                  Total: {formatMoney(invoice.grandTotal, invoice.currency)}
                </span>
              </div>

              <div className="grid gap-4 sm:grid-cols-2">
                <div>
                  <label htmlFor="field-vendor" className="block text-xs font-medium text-slate-700">
                    Vendor Name
                  </label>
                  <input
                    id="field-vendor"
                    type="text"
                    disabled={isReadOnlyReview}
                    value={form.vendorName}
                    onChange={(e) => setForm({ ...form, vendorName: e.target.value })}
                    className={`mt-1 w-full rounded-md border px-3 py-1.5 text-sm ${fieldHighlightClass('vendorName', form.vendorName)}`}
                  />
                </div>
                <div>
                  <label htmlFor="field-number" className="block text-xs font-medium text-slate-700">
                    Invoice Number
                  </label>
                  <input
                    id="field-number"
                    type="text"
                    disabled={isReadOnlyReview}
                    value={form.invoiceNumber}
                    onChange={(e) => setForm({ ...form, invoiceNumber: e.target.value })}
                    className={`mt-1 w-full rounded-md border px-3 py-1.5 text-sm ${fieldHighlightClass('invoiceNumber', form.invoiceNumber)}`}
                  />
                </div>
                <div>
                  <label htmlFor="field-invoice-date" className="block text-xs font-medium text-slate-700">
                    Invoice Date
                  </label>
                  <input
                    id="field-invoice-date"
                    type="date"
                    disabled={isReadOnlyReview}
                    value={form.invoiceDate}
                    onChange={(e) => setForm({ ...form, invoiceDate: e.target.value })}
                    className={`mt-1 w-full rounded-md border px-3 py-1.5 text-sm ${fieldHighlightClass('invoiceDate', form.invoiceDate)}`}
                  />
                </div>
                <div>
                  <label htmlFor="field-due-date" className="block text-xs font-medium text-slate-700">
                    Due Date
                  </label>
                  <input
                    id="field-due-date"
                    type="date"
                    disabled={isReadOnlyReview}
                    value={form.dueDate}
                    onChange={(e) => setForm({ ...form, dueDate: e.target.value })}
                    className="mt-1 w-full rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm"
                  />
                </div>
                <div>
                  <label htmlFor="field-currency" className="block text-xs font-medium text-slate-700">
                    Currency (ISO-4217)
                  </label>
                  <input
                    id="field-currency"
                    type="text"
                    maxLength={3}
                    placeholder="GBP"
                    disabled={isReadOnlyReview}
                    value={form.currency}
                    onChange={(e) => setForm({ ...form, currency: e.target.value })}
                    className={`mt-1 w-full rounded-md border px-3 py-1.5 text-sm uppercase ${fieldHighlightClass('currency', form.currency)}`}
                  />
                </div>
                <div>
                  <label htmlFor="field-subtotal" className="block text-xs font-medium text-slate-700">
                    Subtotal
                  </label>
                  <input
                    id="field-subtotal"
                    type="number"
                    step="0.01"
                    disabled={isReadOnlyReview}
                    value={form.subtotal}
                    onChange={(e) => setForm({ ...form, subtotal: e.target.value })}
                    className={`mt-1 w-full rounded-md border px-3 py-1.5 text-sm tabular-nums ${fieldHighlightClass('subtotal', form.subtotal)}`}
                  />
                </div>
                <div>
                  <label htmlFor="field-tax" className="block text-xs font-medium text-slate-700">
                    Tax Amount
                  </label>
                  <input
                    id="field-tax"
                    type="number"
                    step="0.01"
                    disabled={isReadOnlyReview}
                    value={form.taxAmount}
                    onChange={(e) => setForm({ ...form, taxAmount: e.target.value })}
                    className={`mt-1 w-full rounded-md border px-3 py-1.5 text-sm tabular-nums ${fieldHighlightClass('taxAmount', form.taxAmount)}`}
                  />
                </div>
                <div>
                  <label htmlFor="field-grand-total" className="block text-xs font-medium text-slate-700">
                    Grand Total
                  </label>
                  <input
                    id="field-grand-total"
                    type="number"
                    step="0.01"
                    disabled={isReadOnlyReview}
                    value={form.grandTotal}
                    onChange={(e) => setForm({ ...form, grandTotal: e.target.value })}
                    className={`mt-1 w-full rounded-md border px-3 py-1.5 text-sm tabular-nums ${fieldHighlightClass('grandTotal', form.grandTotal)}`}
                  />
                </div>
              </div>

              {/* Line Items */}
              <div className="space-y-3">
                <div className="flex items-center justify-between">
                  <h3 className="text-sm font-semibold text-slate-900">Line Items ({form.lineItems.length})</h3>
                  {!isReadOnlyReview && (
                    <button
                      type="button"
                      onClick={addLineItem}
                      className="rounded-md border border-slate-300 bg-white px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
                    >
                      + Add Line
                    </button>
                  )}
                </div>

                {form.lineItems.length === 0 ? (
                  <p className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-900">
                    No line items extracted yet. Run AI extraction or add line items manually.
                  </p>
                ) : (
                  <div className="overflow-x-auto rounded-lg border border-slate-200">
                    <table className="min-w-full divide-y divide-slate-200 text-xs">
                      <thead className="bg-slate-50 font-medium text-slate-600">
                        <tr>
                          <th className="px-2 py-2">#</th>
                          <th className="px-2 py-2 text-left">Description</th>
                          <th className="px-2 py-2 text-left">Qty</th>
                          <th className="px-2 py-2 text-left">Unit Price</th>
                          <th className="px-2 py-2 text-left">Line Total</th>
                          {!isReadOnlyReview && <th className="px-2 py-2" />}
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-200 bg-white">
                        {form.lineItems.map((line, index) => (
                          <tr key={index}>
                            <td className="px-2 py-2 font-mono text-slate-500">{line.lineNumber}</td>
                            <td className="px-2 py-2">
                              <input
                                type="text"
                                aria-label={`Line ${line.lineNumber} description`}
                                disabled={isReadOnlyReview}
                                value={line.description}
                                onChange={(e) => updateLineItem(index, 'description', e.target.value)}
                                className="w-full min-w-36 rounded border border-slate-300 px-2 py-1"
                              />
                            </td>
                            <td className="px-2 py-2">
                              <input
                                type="number"
                                step="0.0001"
                                aria-label={`Line ${line.lineNumber} quantity`}
                                disabled={isReadOnlyReview}
                                value={line.quantity}
                                onChange={(e) => updateLineItem(index, 'quantity', e.target.value)}
                                className="w-24 rounded border border-slate-300 px-2 py-1 tabular-nums"
                              />
                            </td>
                            <td className="px-2 py-2">
                              <input
                                type="number"
                                step="0.0001"
                                aria-label={`Line ${line.lineNumber} unit price`}
                                disabled={isReadOnlyReview}
                                value={line.unitPrice}
                                onChange={(e) => updateLineItem(index, 'unitPrice', e.target.value)}
                                className="w-24 rounded border border-slate-300 px-2 py-1 tabular-nums"
                              />
                            </td>
                            <td className="px-2 py-2">
                              <input
                                type="number"
                                step="0.01"
                                aria-label={`Line ${line.lineNumber} line total`}
                                disabled={isReadOnlyReview}
                                value={line.lineTotal}
                                onChange={(e) => updateLineItem(index, 'lineTotal', e.target.value)}
                                className="w-24 rounded border border-slate-300 px-2 py-1 tabular-nums"
                              />
                            </td>
                            {!isReadOnlyReview && (
                              <td className="px-2 py-2 text-right">
                                <button
                                  type="button"
                                  onClick={() => removeLineItem(index)}
                                  className="text-rose-700 hover:underline"
                                >
                                  Remove
                                </button>
                              </td>
                            )}
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
              </div>

              {!isReadOnlyReview && (
                <div className="grid gap-3 border-t border-slate-200 pt-4 sm:grid-cols-3">
                  <div className="sm:col-span-2">
                    <label htmlFor="correction-reason" className="block text-xs font-medium text-slate-600">
                      Correction Reason (recorded in audit log)
                    </label>
                    <input
                      id="correction-reason"
                      type="text"
                      value={form.correctionReason}
                      onChange={(e) => setForm({ ...form, correctionReason: e.target.value })}
                      placeholder="e.g. Fixed misread unit price from invoice PDF"
                      className="mt-1 w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm"
                    />
                  </div>
                  <div className="flex items-end justify-end">
                    <button
                      type="submit"
                      disabled={Boolean(actionBusy)}
                      className="w-full rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white hover:bg-slate-800 disabled:opacity-50"
                    >
                      Save Corrections
                    </button>
                  </div>
                </div>
              )}
            </form>
          )}

          {/* Live Verification Checks Summary (when run in session) */}
          {verificationResult && (
            <section aria-label="Latest verification checks" className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-3">
              <h2 className="text-sm font-semibold text-slate-900">Java Verification Outcomes</h2>
              {verificationResult.potentialDuplicates?.length > 0 && (
                <div className="rounded-lg border border-amber-300 bg-amber-50 p-3 text-xs text-amber-950">
                  <p className="font-semibold">Potential Duplicate Matches Detected:</p>
                  <ul className="mt-1 list-disc pl-4">
                    {verificationResult.potentialDuplicates.map((dup) => (
                      <li key={dup.invoiceId}>
                        Invoice #{dup.invoiceId} ({dup.originalFileName}) · {dup.vendorName} / {dup.invoiceNumber}
                      </li>
                    ))}
                  </ul>
                </div>
              )}
              <div className="grid gap-2 sm:grid-cols-2 text-xs">
                {verificationResult.failedChecks?.map((c, idx) => (
                  <div key={`f-${idx}`} className="rounded-md border border-rose-200 bg-rose-50 p-2.5 text-rose-900">
                    <span className="font-semibold">FAILED · {c.checkName}</span>
                    <p className="mt-0.5">{c.detail}</p>
                  </div>
                ))}
                {verificationResult.notVerifiableChecks?.map((c, idx) => (
                  <div key={`nv-${idx}`} className="rounded-md border border-amber-200 bg-amber-50 p-2.5 text-amber-950">
                    <span className="font-semibold">NOT_VERIFIABLE · {c.checkName}</span>
                    <p className="mt-0.5">{c.detail}</p>
                  </div>
                ))}
                {verificationResult.warnings?.map((c, idx) => (
                  <div key={`w-${idx}`} className="rounded-md border border-amber-200 bg-amber-50/60 p-2.5 text-amber-900">
                    <span className="font-semibold">WARNING · {c.checkName}</span>
                    <p className="mt-0.5">{c.detail}</p>
                  </div>
                ))}
                {verificationResult.passedChecks?.map((c, idx) => (
                  <div key={`p-${idx}`} className="rounded-md border border-emerald-200 bg-emerald-50/70 p-2.5 text-emerald-900">
                    <span className="font-semibold">PASSED · {c.checkName}</span>
                    <p className="mt-0.5">{c.detail}</p>
                  </div>
                ))}
              </div>
            </section>
          )}

          {/* Verification Issues */}
          <section aria-label="Verification issues" className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-3">
            <h2 className="text-base font-semibold text-slate-900">Verification Issues ({issues.length})</h2>
            {issues.length === 0 ? (
              <p className="text-xs text-slate-500">No verification issues recorded for this invoice.</p>
            ) : (
              <ul className="space-y-3">
                {issues.map((issue) => (
                  <li
                    key={issue.id}
                    className={`rounded-lg border p-3.5 text-xs ${
                      issue.resolved ? 'border-slate-200 bg-slate-50 opacity-80' : 'border-rose-200 bg-white'
                    }`}
                  >
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="flex flex-wrap items-center gap-2">
                        <StatusBadge value={issue.severity} variant="severity" />
                        <span className="font-semibold text-slate-900">{issue.issueType}</span>
                        {issue.fieldName && (
                          <span className="rounded bg-slate-100 px-1.5 py-0.5 font-mono text-slate-700">
                            {issue.fieldName}
                          </span>
                        )}
                        {issue.blocksApproval && !issue.resolved && (
                          <span className="rounded bg-rose-100 px-1.5 py-0.5 font-semibold text-rose-900">
                            Blocks Approval
                          </span>
                        )}
                        {issue.resolved && (
                          <span className="rounded bg-emerald-100 px-1.5 py-0.5 font-semibold text-emerald-800">
                            Resolved {issue.resolvedAt ? `(${formatTimestamp(issue.resolvedAt)})` : ''}
                          </span>
                        )}
                      </div>

                      {!issue.resolved && !isReadOnlyReview && (
                        <button
                          type="button"
                          onClick={() => {
                            setResolvingIssueId((prev) => (prev === issue.id ? null : issue.id))
                            setResolveReason('')
                          }}
                          className="rounded-md border border-slate-300 bg-white px-2.5 py-1 font-medium text-slate-700 hover:bg-slate-100"
                        >
                          Resolve Issue
                        </button>
                      )}
                    </div>

                    <p className="mt-2 text-sm text-slate-800">{issue.message}</p>

                    {resolvingIssueId === issue.id && (
                      <div className="mt-3 flex flex-wrap items-center gap-2 border-t border-slate-200 pt-3">
                        <input
                          type="text"
                          aria-label={`Resolution reason for issue ${issue.id}`}
                          value={resolveReason}
                          onChange={(e) => setResolveReason(e.target.value)}
                          placeholder="Enter resolution justification..."
                          className="flex-1 rounded-md border border-slate-300 px-3 py-1.5 text-xs"
                        />
                        <button
                          type="button"
                          disabled={!resolveReason.trim() || Boolean(actionBusy)}
                          onClick={() => handleResolveIssueSubmit(issue.id)}
                          className="rounded-md bg-slate-900 px-3 py-1.5 text-xs font-medium text-white disabled:opacity-50"
                        >
                          Confirm Resolve
                        </button>
                      </div>
                    )}
                  </li>
                ))}
              </ul>
            )}
          </section>
        </div>
      </div>
    </div>
  )
}