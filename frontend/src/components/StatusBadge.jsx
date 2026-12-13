const VERIFICATION_STYLES = {
  PENDING_EXTRACTION: 'border-slate-200 bg-slate-100 text-slate-700',
  EXTRACTED: 'border-sky-200 bg-sky-50 text-sky-800',
  EXTRACTION_FAILED: 'border-rose-200 bg-rose-50 text-rose-800',
  VALID: 'border-emerald-200 bg-emerald-50 text-emerald-800',
  VALIDATION_FAILED: 'border-rose-200 bg-rose-50 text-rose-800',
  POTENTIAL_DUPLICATE: 'border-amber-300 bg-amber-50 text-amber-900',
  CONFIRMED_DUPLICATE: 'border-rose-300 bg-rose-100 text-rose-900',
  UNCERTAIN_EXTRACTION: 'border-amber-200 bg-amber-50 text-amber-900',
  MISSING_INFORMATION: 'border-amber-200 bg-amber-50 text-amber-900',
}

const REVIEW_STYLES = {
  PENDING_REVIEW: 'border-sky-200 bg-sky-50 text-sky-800',
  REQUIRES_ATTENTION: 'border-amber-300 bg-amber-50 text-amber-900',
  APPROVED: 'border-emerald-300 bg-emerald-50 text-emerald-900',
  REJECTED: 'border-rose-300 bg-rose-50 text-rose-900',
}

const SEVERITY_STYLES = {
  CRITICAL: 'border-rose-300 bg-rose-100 text-rose-900',
  ERROR: 'border-rose-200 bg-rose-50 text-rose-800',
  WARNING: 'border-amber-200 bg-amber-50 text-amber-900',
  INFO: 'border-slate-200 bg-slate-100 text-slate-700',
}

const STATUS_LABELS = {
  PENDING_EXTRACTION: 'Pending Extraction',
  EXTRACTED: 'Extracted (Needs Verification)',
  EXTRACTION_FAILED: 'Extraction Failed',
  VALID: 'Verified Valid',
  VALIDATION_FAILED: 'Validation Failed',
  POTENTIAL_DUPLICATE: 'Potential Duplicate',
  CONFIRMED_DUPLICATE: 'Confirmed Duplicate',
  UNCERTAIN_EXTRACTION: 'Uncertain Extraction',
  MISSING_INFORMATION: 'Missing Information',
  PENDING_REVIEW: 'Pending Review',
  REQUIRES_ATTENTION: 'Requires Attention',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
}

export function StatusBadge({ value, variant = 'verification' }) {
  if (!value) return null
  const palette =
    variant === 'review'
      ? REVIEW_STYLES[value]
      : variant === 'severity'
        ? SEVERITY_STYLES[value]
        : VERIFICATION_STYLES[value]
  const label = STATUS_LABELS[value] || value
  return (
    <span
      className={`inline-flex items-center rounded-md border px-2 py-0.5 text-xs font-medium ${
        palette || 'border-slate-200 bg-slate-100 text-slate-700'
      }`}
    >
      {label}
    </span>
  )
}

export function formatMoney(amount, currency) {
  if (amount === null || amount === undefined || amount === '') {
    return 'Missing'
  }
  const numeric = Number(amount)
  if (Number.isNaN(numeric)) {
    return String(amount)
  }
  const formatted = numeric.toLocaleString('en-GB', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  })
  return currency ? `${currency} ${formatted}` : `${formatted} (Currency unknown)`
}

export function formatTimestamp(isoString) {
  if (!isoString) return '—'
  const parsed = new Date(isoString)
  if (Number.isNaN(parsed.getTime())) return String(isoString)
  return parsed.toLocaleString('en-GB', {
    year: 'numeric',
    month: 'short',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  })
}