import apiClient from './api'

export async function getDashboardStats() {
  const { data } = await apiClient.get('/invoices/stats')
  return data
}

export async function listInvoices(params = {}) {
  const cleanParams = Object.fromEntries(
    Object.entries(params).filter(([, value]) => value !== '' && value !== null && value !== undefined)
  )
  const { data } = await apiClient.get('/invoices', { params: cleanParams })
  return data
}

export async function uploadInvoice(file, onUploadProgress) {
  const formData = new FormData()
  formData.append('file', file)
  const { data } = await apiClient.post('/invoices', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
    onUploadProgress: (progressEvent) => {
      if (!onUploadProgress || !progressEvent.total) return
      const pct = Math.min(100, Math.round((progressEvent.loaded * 100) / progressEvent.total))
      onUploadProgress(pct)
    },
  })
  return data
}

export async function extractInvoice(id) {
  const { data } = await apiClient.post(`/invoices/${id}/extract`)
  return data
}

export async function verifyInvoice(id) {
  const { data } = await apiClient.post(`/invoices/${id}/verify`)
  return data
}

export async function getInvoiceDetail(id) {
  const { data } = await apiClient.get(`/invoices/${id}`)
  return data
}

export async function getInvoiceItems(id) {
  const { data } = await apiClient.get(`/invoices/${id}/items`)
  return data
}

export async function getInvoiceIssues(id) {
  const { data } = await apiClient.get(`/invoices/${id}/issues`)
  return data
}

export async function getInvoiceAuditLogs(id) {
  const { data } = await apiClient.get(`/invoices/${id}/audit-logs`)
  return data
}

export async function getApprovalReadiness(id) {
  const { data } = await apiClient.get(`/invoices/${id}/approval-readiness`)
  return data
}

export async function fetchInvoiceDocumentBlob(id) {
  const response = await apiClient.get(`/invoices/${id}/file`, {
    responseType: 'blob',
  })
  const contentType = response.headers?.['content-type'] || response.data?.type || 'application/octet-stream'
  const url = URL.createObjectURL(response.data)
  return { url, contentType }
}

export async function resolveIssue(invoiceId, issueId, payload) {
  const { data } = await apiClient.post(`/invoices/${invoiceId}/issues/${issueId}/resolve`, payload)
  return data
}

export async function saveCorrections(invoiceId, payload) {
  const { data } = await apiClient.put(`/invoices/${invoiceId}/corrections`, payload)
  return data
}

export async function approveInvoice(invoiceId, payload) {
  const { data } = await apiClient.post(`/invoices/${invoiceId}/approve`, payload)
  return data
}

export async function rejectInvoice(invoiceId, payload) {
  const { data } = await apiClient.post(`/invoices/${invoiceId}/reject`, payload)
  return data
}

export async function archiveInvoice(invoiceId) {
  const { data } = await apiClient.patch(`/invoices/${invoiceId}/archive`)
  return data
}