import axios from 'axios'

export class ApiError extends Error {
  constructor({ status, errorCode, message, details = [], path = '' }) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.errorCode = errorCode
    this.details = details
    this.path = path
  }
}

const DEFAULT_MESSAGES_BY_STATUS = {
  400: 'The request contains invalid or missing values. Check highlighted fields and retry.',
  403: 'Supervisor authorization is required to perform this override action.',
  404: 'The requested invoice or verification record could not be found.',
  409: 'This action conflicts with the current invoice state or a concurrent update. Refresh and review latest state.',
  413: 'The selected file exceeds the maximum allowed upload size (10 MB).',
  429: 'Gemini AI rate limit reached. Wait briefly and retry extraction.',
  503: 'AI extraction service is temporarily busy or not configured. Please retry shortly.',
  504: 'AI extraction timed out while contacting the provider. Your uploaded invoice remains saved; please retry.',
}

export function normalizeApiError(error) {
  if (error instanceof ApiError) {
    return error
  }
  if (axios.isAxiosError(error)) {
    const status = error.response?.status ?? 0
    const data = error.response?.data

    if (data && typeof data === 'object' && !(data instanceof Blob)) {
      return new ApiError({
        status,
        errorCode: data.errorCode || `HTTP_${status || 'NETWORK_ERROR'}`,
        message: data.message || DEFAULT_MESSAGES_BY_STATUS[status] || error.message || 'Request failed.',
        details: Array.isArray(data.details) ? data.details : [],
        path: data.path || '',
      })
    }

    if (status === 0) {
      return new ApiError({
        status: 0,
        errorCode: 'NETWORK_ERROR',
        message: 'Unable to reach the InvoiceGuard backend API. Confirm the server is running.',
      })
    }

    return new ApiError({
      status,
      errorCode: `HTTP_${status}`,
      message: DEFAULT_MESSAGES_BY_STATUS[status] || error.message || `Request failed with status ${status}.`,
    })
  }

  return new ApiError({
    status: 0,
    errorCode: 'CLIENT_ERROR',
    message: error?.message || 'An unexpected client error occurred.',
  })
}

const apiClient = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 60000,
  headers: {
    Accept: 'application/json',
  },
})

apiClient.interceptors.response.use(
  (response) => response,
  (error) => Promise.reject(normalizeApiError(error))
)

export default apiClient