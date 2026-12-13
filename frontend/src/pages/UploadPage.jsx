import { useState } from 'react'
import { StatusBadge } from '../components/StatusBadge'
import { extractInvoice, uploadInvoice, verifyInvoice } from '../services/invoiceApi'

const MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024
const ALLOWED_EXTENSIONS = ['pdf', 'jpg', 'jpeg', 'png']
const ALLOWED_MIME_TYPES = ['application/pdf', 'image/jpeg', 'image/png']

function validateSelectedFile(file) {
  if (!file) {
    return 'Select a PDF, JPG, or PNG invoice document.'
  }
  if (file.size === 0) {
    return 'Selected file is empty (0 bytes).'
  }
  if (file.size > MAX_FILE_SIZE_BYTES) {
    return 'File exceeds the 10 MB maximum upload limit.'
  }
  const ext = file.name.includes('.') ? file.name.split('.').pop().toLowerCase() : ''
  if (!ALLOWED_EXTENSIONS.includes(ext)) {
    return 'Unsupported file extension. Only PDF, JPG, JPEG, and PNG files are permitted.'
  }
  if (file.type && !ALLOWED_MIME_TYPES.includes(file.type.toLowerCase())) {
    return `Unsupported file type (${file.type}). Upload a valid PDF, JPG, or PNG document.`
  }
  return null
}

export function UploadPage({ onNavigate }) {
  const [selectedFile, setSelectedFile] = useState(null)
  const [dragActive, setDragActive] = useState(false)
  const [validationError, setValidationError] = useState(null)
  const [uploading, setUploading] = useState(false)
  const [uploadProgress, setUploadProgress] = useState(0)
  const [uploadedInvoice, setUploadedInvoice] = useState(null)
  const [processingStep, setProcessingStep] = useState('')
  const [apiError, setApiError] = useState(null)

  const handleFilePicked = (file) => {
    setApiError(null)
    setUploadedInvoice(null)
    setUploadProgress(0)
    const err = validateSelectedFile(file)
    if (err) {
      setValidationError(err)
      setSelectedFile(null)
      return
    }
    setValidationError(null)
    setSelectedFile(file)
  }

  const handleDrop = (event) => {
    event.preventDefault()
    setDragActive(false)
    const dropped = event.dataTransfer?.files?.[0]
    if (dropped) {
      handleFilePicked(dropped)
    }
  }

  const handleUploadSubmit = async (event) => {
    event.preventDefault()
    if (!selectedFile || uploading) return

    setUploading(true)
    setApiError(null)
    setUploadProgress(0)
    try {
      const created = await uploadInvoice(selectedFile, (pct) => setUploadProgress(pct))
      setUploadedInvoice(created)
    } catch (err) {
      setApiError(err.message || 'Invoice upload failed.')
    } finally {
      setUploading(false)
    }
  }

  const handleExtractAndVerify = async () => {
    if (!uploadedInvoice || processingStep) return
    setApiError(null)
    try {
      setProcessingStep('Running Gemini AI extraction...')
      await extractInvoice(uploadedInvoice.id)
      setProcessingStep('Running independent Java financial & duplicate verification...')
      await verifyInvoice(uploadedInvoice.id)
      onNavigate(`/invoices/${uploadedInvoice.id}`)
    } catch (err) {
      setApiError(err.message || 'Extraction or verification failed.')
    } finally {
      setProcessingStep('')
    }
  }

  return (
    <div className="mx-auto max-w-3xl space-y-6">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight text-slate-900">Upload Supplier Invoice</h1>
        <p className="mt-1 text-sm text-slate-600">
          Documents are hashed (SHA-256) on upload to reject exact duplicate submissions. Supported formats: PDF, JPG, PNG up to 10 MB.
        </p>
      </div>

      <form onSubmit={handleUploadSubmit} className="rounded-xl border border-slate-200 bg-white p-6 shadow-xs space-y-5">
        <div
          onDragOver={(e) => {
            e.preventDefault()
            setDragActive(true)
          }}
          onDragLeave={() => setDragActive(false)}
          onDrop={handleDrop}
          className={`flex flex-col items-center justify-center rounded-lg border-2 border-dashed px-6 py-10 text-center transition-colors ${
            dragActive ? 'border-slate-900 bg-slate-100' : 'border-slate-300 bg-slate-50'
          }`}
        >
          <p className="text-sm font-medium text-slate-800">Drag and drop an invoice document here</p>
          <p className="mt-1 text-xs text-slate-500">or select a file from your computer</p>
          <label className="mt-4 cursor-pointer rounded-md border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-100">
            Choose File
            <input
              type="file"
              aria-label="Invoice file input"
              accept=".pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png"
              className="sr-only"
              onChange={(e) => handleFilePicked(e.target.files?.[0] || null)}
            />
          </label>
          {selectedFile && (
            <p className="mt-4 text-xs font-medium text-slate-700">
              Selected: <span className="font-semibold">{selectedFile.name}</span> ({(selectedFile.size / 1024).toFixed(1)} KB)
            </p>
          )}
        </div>

        {validationError && (
          <div role="alert" className="rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-800">
            {validationError}
          </div>
        )}

        {apiError && (
          <div role="alert" className="rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-800">
            {apiError}
          </div>
        )}

        {uploading && (
          <div className="space-y-1">
            <div className="flex justify-between text-xs text-slate-600">
              <span>Uploading invoice...</span>
              <span>{uploadProgress}%</span>
            </div>
            <div className="h-2 w-full overflow-hidden rounded-full bg-slate-200">
              <div
                className="h-full bg-slate-900 transition-all"
                style={{ width: `${uploadProgress}%` }}
              />
            </div>
          </div>
        )}

        <div className="flex items-center justify-end gap-3">
          <button
            type="button"
            onClick={() => onNavigate('/invoices')}
            className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
          >
            Cancel
          </button>
          <button
            type="submit"
            disabled={!selectedFile || uploading}
            className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-50"
          >
            {uploading ? 'Uploading...' : 'Upload Invoice'}
          </button>
        </div>
      </form>

      {uploadedInvoice && (
        <section aria-label="Upload confirmation" className="rounded-xl border border-emerald-200 bg-emerald-50 p-6 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 className="text-base font-semibold text-emerald-950">
                Invoice #{uploadedInvoice.id} Uploaded Successfully
              </h2>
              <p className="text-xs text-emerald-800">
                Stored securely as original document: {uploadedInvoice.originalFileName}
              </p>
            </div>
            <StatusBadge value={uploadedInvoice.verificationStatus} variant="verification" />
          </div>

          {processingStep && (
            <div role="status" className="rounded-lg border border-sky-200 bg-white px-4 py-3 text-sm text-sky-900">
              {processingStep}
            </div>
          )}

          <div className="flex flex-wrap items-center gap-3">
            <button
              type="button"
              disabled={Boolean(processingStep)}
              onClick={handleExtractAndVerify}
              className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white hover:bg-slate-800 disabled:opacity-50"
            >
              {processingStep ? 'Processing...' : 'Extract with Gemini & Verify'}
            </button>
            <button
              type="button"
              disabled={Boolean(processingStep)}
              onClick={() => onNavigate(`/invoices/${uploadedInvoice.id}`)}
              className="rounded-lg border border-emerald-300 bg-white px-4 py-2 text-sm font-medium text-emerald-900 hover:bg-emerald-100"
            >
              Open Invoice Details
            </button>
          </div>
        </section>
      )}
    </div>
  )
}