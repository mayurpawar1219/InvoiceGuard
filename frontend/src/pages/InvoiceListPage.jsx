import { useEffect, useState } from 'react'
import { StatusBadge, formatMoney } from '../components/StatusBadge'
import { listInvoices } from '../services/invoiceApi'

function readInitialFilter(key) {
  if (typeof window === 'undefined') return ''
  const params = new URLSearchParams(window.location.search)
  return params.get(key) || ''
}

export function InvoiceListPage({ onNavigate }) {
  const [query, setQuery] = useState(() => readInitialFilter('query'))
  const [appliedQuery, setAppliedQuery] = useState(() => readInitialFilter('query'))
  const [reviewStatus, setReviewStatus] = useState(() => readInitialFilter('reviewStatus'))
  const [verificationStatus, setVerificationStatus] = useState(() => readInitialFilter('verificationStatus'))
  const [sortBy, setSortBy] = useState('createdAt')
  const [direction, setDirection] = useState('DESC')
  const [page, setPage] = useState(0)
  const [data, setData] = useState(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)

  const fetchInvoices = async () => {
    setLoading(true)
    setError(null)
    try {
      const response = await listInvoices({
        page,
        size: 10,
        sortBy,
        direction,
        query: appliedQuery,
        reviewStatus,
        verificationStatus,
      })
      setData(response)
    } catch (err) {
      setError(err.message || 'Failed to load invoices.')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    fetchInvoices()
  }, [page, sortBy, direction, appliedQuery, reviewStatus, verificationStatus])

  const handleSearchSubmit = (e) => {
    e.preventDefault()
    setPage(0)
    setAppliedQuery(query.trim())
  }

  const handleReset = () => {
    setQuery('')
    setAppliedQuery('')
    setReviewStatus('')
    setVerificationStatus('')
    setSortBy('createdAt')
    setDirection('DESC')
    setPage(0)
  }

  const invoices = data?.content || []

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-slate-900">Supplier Invoices</h1>
          <p className="mt-1 text-sm text-slate-600">
            Inspect extracted invoices, verification outcomes, and review decisions.
          </p>
        </div>
        <button
          type="button"
          onClick={() => onNavigate('/upload')}
          className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white hover:bg-slate-800"
        >
          + Upload Invoice
        </button>
      </div>

      <section className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs space-y-4">
        <form onSubmit={handleSearchSubmit} className="grid gap-3 md:grid-cols-5">
          <div className="md:col-span-2">
            <label htmlFor="invoice-search" className="block text-xs font-medium text-slate-600">
              Search Vendor, Invoice #, or Filename
            </label>
            <div className="mt-1 flex gap-2">
              <input
                id="invoice-search"
                type="text"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="e.g. Acme Ltd or INV-2026"
                className="w-full rounded-md border border-slate-300 px-3 py-1.5 text-sm focus:border-slate-900 focus:outline-none"
              />
              <button
                type="submit"
                className="rounded-md bg-slate-900 px-3 py-1.5 text-sm font-medium text-white hover:bg-slate-800"
              >
                Search
              </button>
            </div>
          </div>

          <div>
            <label htmlFor="review-filter" className="block text-xs font-medium text-slate-600">
              Review Status
            </label>
            <select
              id="review-filter"
              value={reviewStatus}
              onChange={(e) => {
                setPage(0)
                setReviewStatus(e.target.value)
              }}
              className="mt-1 w-full rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm"
            >
              <option value="">All Review Statuses</option>
              <option value="PENDING_REVIEW">Pending Review</option>
              <option value="REQUIRES_ATTENTION">Requires Attention</option>
              <option value="APPROVED">Approved</option>
              <option value="REJECTED">Rejected</option>
            </select>
          </div>

          <div>
            <label htmlFor="verification-filter" className="block text-xs font-medium text-slate-600">
              Verification Status
            </label>
            <select
              id="verification-filter"
              value={verificationStatus}
              onChange={(e) => {
                setPage(0)
                setVerificationStatus(e.target.value)
              }}
              className="mt-1 w-full rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm"
            >
              <option value="">All Verification Statuses</option>
              <option value="PENDING_EXTRACTION">Pending Extraction</option>
              <option value="EXTRACTED">Extracted</option>
              <option value="EXTRACTION_FAILED">Extraction Failed</option>
              <option value="VALID">Verified Valid</option>
              <option value="VALIDATION_FAILED">Validation Failed</option>
              <option value="POTENTIAL_DUPLICATE">Potential Duplicate</option>
              <option value="UNCERTAIN_EXTRACTION">Uncertain Extraction</option>
              <option value="MISSING_INFORMATION">Missing Information</option>
            </select>
          </div>

          <div className="flex items-end gap-2">
            <div className="flex-1">
              <label htmlFor="sort-select" className="block text-xs font-medium text-slate-600">
                Sort By
              </label>
              <select
                id="sort-select"
                value={`${sortBy}:${direction}`}
                onChange={(e) => {
                  const [field, dir] = e.target.value.split(':')
                  setPage(0)
                  setSortBy(field)
                  setDirection(dir)
                }}
                className="mt-1 w-full rounded-md border border-slate-300 bg-white px-2 py-1.5 text-sm"
              >
                <option value="createdAt:DESC">Newest Uploaded</option>
                <option value="invoiceDate:DESC">Invoice Date (Newest)</option>
                <option value="grandTotal:DESC">Amount (High → Low)</option>
                <option value="vendorName:ASC">Vendor (A → Z)</option>
              </select>
            </div>
            <button
              type="button"
              onClick={handleReset}
              className="rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm text-slate-700 hover:bg-slate-50"
            >
              Reset
            </button>
          </div>
        </form>
      </section>

      {loading && (
        <div role="status" className="rounded-xl border border-slate-200 bg-white p-10 text-center text-sm text-slate-600">
          Loading invoices...
        </div>
      )}

      {!loading && error && (
        <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-5 text-sm text-rose-900">
          <p className="font-semibold">Failed to fetch invoices</p>
          <p className="mt-1">{error}</p>
          <button
            type="button"
            onClick={fetchInvoices}
            className="mt-3 rounded-md border border-rose-300 bg-white px-3 py-1.5 text-xs font-medium text-rose-800 hover:bg-rose-100"
          >
            Retry
          </button>
        </div>
      )}

      {!loading && !error && invoices.length === 0 && (
        <div className="rounded-xl border border-slate-200 bg-white p-10 text-center">
          <p className="text-sm font-medium text-slate-800">No invoices match the current criteria.</p>
          <p className="mt-1 text-xs text-slate-500">Upload a new invoice or clear active search filters.</p>
        </div>
      )}

      {!loading && !error && invoices.length > 0 && (
        <section className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs">
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
              <thead className="bg-slate-50 text-xs font-medium uppercase text-slate-500">
                <tr>
                  <th className="px-4 py-3">ID</th>
                  <th className="px-4 py-3">Vendor</th>
                  <th className="px-4 py-3">Invoice #</th>
                  <th className="px-4 py-3">Invoice Date</th>
                  <th className="px-4 py-3">Total Amount</th>
                  <th className="px-4 py-3">Verification</th>
                  <th className="px-4 py-3">Review Status</th>
                  <th className="px-4 py-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200 bg-white">
                {invoices.map((inv) => (
                  <tr key={inv.id} className="hover:bg-slate-50">
                    <td className="px-4 py-3 font-mono text-xs text-slate-500">#{inv.id}</td>
                    <td className="px-4 py-3 font-medium text-slate-900">
                      {inv.vendorName || <span className="text-amber-700">Missing ({inv.originalFileName})</span>}
                    </td>
                    <td className="px-4 py-3 text-slate-700">
                      {inv.invoiceNumber || <span className="text-amber-700">Missing</span>}
                    </td>
                    <td className="px-4 py-3 text-slate-700">{inv.invoiceDate || 'Missing'}</td>
                    <td className="px-4 py-3 tabular-nums text-slate-800">
                      {formatMoney(inv.grandTotal, inv.currency)}
                    </td>
                    <td className="px-4 py-3">
                      <StatusBadge value={inv.verificationStatus} variant="verification" />
                    </td>
                    <td className="px-4 py-3">
                      <StatusBadge value={inv.reviewStatus} variant="review" />
                    </td>
                    <td className="px-4 py-3 text-right">
                      <button
                        type="button"
                        onClick={() => onNavigate(`/invoices/${inv.id}`)}
                        className="rounded-md border border-slate-300 bg-white px-3 py-1 text-xs font-medium text-slate-700 hover:bg-slate-100"
                      >
                        Review
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-200 bg-slate-50 px-4 py-3 text-xs text-slate-600">
            <span>
              Page {data.page + 1} of {Math.max(1, data.totalPages)} · {data.totalElements} invoice(s)
            </span>
            <div className="flex gap-2">
              <button
                type="button"
                disabled={data.first}
                onClick={() => setPage((p) => Math.max(0, p - 1))}
                className="rounded-md border border-slate-300 bg-white px-3 py-1 font-medium text-slate-700 hover:bg-slate-100 disabled:opacity-40"
              >
                Previous
              </button>
              <button
                type="button"
                disabled={data.last}
                onClick={() => setPage((p) => p + 1)}
                className="rounded-md border border-slate-300 bg-white px-3 py-1 font-medium text-slate-700 hover:bg-slate-100 disabled:opacity-40"
              >
                Next
              </button>
            </div>
          </div>
        </section>
      )}
    </div>
  )
}