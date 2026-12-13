import { useEffect, useState } from 'react'
import { LayoutShell } from './components/LayoutShell'
import { DashboardPage } from './pages/DashboardPage'
import { InvoiceDetailPage } from './pages/InvoiceDetailPage'
import { InvoiceListPage } from './pages/InvoiceListPage'
import { UploadPage } from './pages/UploadPage'

function getFullLocationPath() {
  if (typeof window === 'undefined') return '/'
  return `${window.location.pathname}${window.location.search}`
}

export function App({ initialPath }) {
  const [locationUrl, setLocationUrl] = useState(() => initialPath || getFullLocationPath())

  useEffect(() => {
    const handlePopState = () => {
      setLocationUrl(getFullLocationPath())
    }
    window.addEventListener('popstate', handlePopState)
    return () => window.removeEventListener('popstate', handlePopState)
  }, [])

  const navigate = (targetUrl) => {
    if (typeof window !== 'undefined' && `${window.location.pathname}${window.location.search}` !== targetUrl) {
      window.history.pushState({}, '', targetUrl)
    }
    setLocationUrl(targetUrl)
  }

  const pathname = locationUrl.split('?')[0]
  const detailMatch = pathname.match(/^\/invoices\/(\d+)$/)

  let pageContent
  if (pathname === '/' || pathname === '') {
    pageContent = <DashboardPage onNavigate={navigate} />
  } else if (pathname === '/upload') {
    pageContent = <UploadPage onNavigate={navigate} />
  } else if (pathname === '/invoices') {
    pageContent = <InvoiceListPage onNavigate={navigate} key={locationUrl} />
  } else if (detailMatch) {
    pageContent = <InvoiceDetailPage invoiceId={detailMatch[1]} onNavigate={navigate} />
  } else {
    pageContent = <DashboardPage onNavigate={navigate} />
  }

  return (
    <LayoutShell currentPath={pathname} onNavigate={navigate}>
      {pageContent}
    </LayoutShell>
  )
}

export default App