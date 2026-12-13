import { useEffect, useState } from 'react'
import { StatusBadge, formatMoney } from '../components/StatusBadge'
import { getDashboardStats, listInvoices } from '../services/invoiceApi'

export function DashboardPage({ onNavigate }) {
  const [stats, setStats] = useState(null)
  const [attentionQueue, setAttentionQueue] = useState([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)

  const loadDashboard = async () => {
    setLoading(true)
    setError(null)
    try {
      const [statsData, queueData] = await Promise.all([
        getDashboardStats(),
        listInvoices({ reviewStatus: 'REQUIRES_ATTENTION', page: 0, size: 5, sortBy: 'createdAt', direction: 'DESC' }),
      ])
      setStats(statsData)
      setAttentionQueue(queueData?.content || [])
    } catch (err) {
      setError(err.message || 'Failed to load dashboard metrics.')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    loadDashboard()
  }, [])

  const cards = stats
    ? [
        {
          label: 'Total Active Invoices',
          value: stats.totalInvoices,
          tone: 'border-slate-200 bg-white text-slate-900',
          filter: '/invoices',
        },
        {
          label: 'Pending Review',
          value: stats.pendingReview,
          tone: 'border-sky-200 bg-sky-50/70 text-sky-900',
          filter: '/invoices?reviewStatus=PENDING_REVIEW',
        },
        {
          label: 'Requires Attention',
          value: stats.requiresAttention,
          tone: 'border-amber-300 bg-amber-50/80 text-amber-900',
          filter: '/invoices?reviewStatus=REQUIRES_ATTENTION',
        },
        {
          label: 'Approved',
          value: stats.approved,
          tone: 'border-emerald-200 bg-emerald-50/70 text-emerald-900',
          filter: '/invoices?reviewStatus=APPROVED',
        },
        {
          label: 'Rejected',
          value: stats.rejected,
          tone: 'border-rose-200 bg-rose-50/70 text-rose-900',
          filter: '/invoices?reviewStatus=REJECTED',
        },
      ]
    : []

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-slate-900">
            Accounts Payable Review Dashboard
          </h1>
          <p className="mt-1 text-sm text-slate-600">
            AI extracts invoice data. Java independently verifies totals and duplicates. Clerks resolve uncertainty before approval.
          </p>
        </div>
        <div className="flex items-center gap-3">
          <button
            type="button"
            onClick={() => onNavigate('/invoices')}
            className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
          >
            Browse All Invoices
          </button>
          <button
            type="button"
            onClick={() => onNavigate('/upload')}
            className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white hover:bg-slate-800"
          >
            Upload Invoice
          </button>
        </div>
      </div>

      {loading && (
        <div role="status" className="rounded-xl border border-slate-200 bg-white p-8 text-center text-sm text-slate-600">
          Loading dashboard metrics from InvoiceGuard backend...
        </div>
      )}

      {!loading && error && (
        <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-5 text-sm text-rose-900">
          <p className="font-semibold">Unable to load dashboard data</p>
          <p className="mt-1">{error}</p>
          <button
            type="button"
            onClick={loadDashboard}
            className="mt-3 rounded-md border border-rose-300 bg-white px-3 py-1.5 text-xs font-medium text-rose-800 hover:bg-rose-100"
          >
            Retry
          </button>
        </div>
      )}

      {!loading && !error && stats && (
        <>
          <section aria-label="Invoice summary counts" className="grid gap-4 sm:grid-cols-2 lg:grid-cols-5">
            {cards.map((card) => (
              <button
                key={card.label}
                type="button"
                onClick={() => onNavigate(card.filter)}
                className={`rounded-xl border p-5 text-left transition hover:shadow-xs ${card.tone}`}
              >
                <p className="text-xs font-medium uppercase tracking-wide opacity-75">{card.label}</p>
                <p className="mt-2 text-3xl font-semibold tabular-nums">{card.value}</p>
              </button>
            ))}
          </section>

          <section className="rounded-xl border border-slate-200 bg-white shadow-xs">
            <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4">
              <div>
                <h2 className="text-base font-semibold text-slate-900">Invoices Requiring Attention</h2>
                <p className="text-xs text-slate-500">
                  Flagged for financial discrepancy, potential duplicate, or missing/uncertain data.
                </p>
              </div>
              <button
                type="button"
                onClick={() => onNavigate('/invoices?reviewStatus=REQUIRES_ATTENTION')}
                className="text-xs font-medium text-slate-700 hover:text-slate-900"
              >
                View all →
              </button>
            </div>

            {attentionQueue.length === 0 ? (
              <div className="p-8 text-center text-sm text-slate-500">
                No active invoices currently require clerk attention.
              </div>
            ) : (
              <div className="overflow-x-auto">
                <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
                  <thead className="bg-slate-50 text-xs font-medium uppercase text-slate-500">
                    <tr>
                      <th className="px-5 py-3">Vendor</th>
                      <th className="px-5 py-3">Invoice #</th>
                      <th className="px-5 py-3">Grand Total</th>
                      <th className="px-5 py-3">Verification</th>
                      <th className="px-5 py-3 text-right">Action</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-200 bg-white">
                    {attentionQueue.map((inv) => (
                      <tr key={inv.id} className="hover:bg-slate-50">
                        <td className="px-5 py-3 font-medium text-slate-900">
                          {inv.vendorName || <span className="text-amber-700">Missing Vendor ({inv.originalFileName})</span>}
                        </td>
                        <td className="px-5 py-3 text-slate-700">
                          {inv.invoiceNumber || <span className="text-amber-700">Missing</span>}
                        </td>
                        <td className="px-5 py-3 tabular-nums text-slate-700">
                          {formatMoney(inv.grandTotal, inv.currency)}
                        </td>
                        <td className="px-5 py-3">
                          <StatusBadge value={inv.verificationStatus} variant="verification" />
                        </td>
                        <td className="px-5 py-3 text-right">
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
            )}
          </section>
        </>
      )}
    </div>
  )
}