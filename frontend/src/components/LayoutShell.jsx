export function LayoutShell({ currentPath, onNavigate, children }) {
  const navItems = [
    { path: '/', label: 'Dashboard' },
    { path: '/upload', label: 'Upload Invoice' },
    { path: '/invoices', label: 'Invoices' },
  ]

  const isActive = (itemPath) => {
    if (itemPath === '/') return currentPath === '/'
    return currentPath === itemPath || currentPath.startsWith(`${itemPath}/`)
  }

  return (
    <div className="min-h-screen flex flex-col bg-slate-50 text-slate-900">
      <header className="border-b border-slate-200 bg-white">
        <div className="mx-auto flex max-w-7xl flex-wrap items-center justify-between gap-4 px-4 py-3 sm:px-6">
          <div className="flex items-center gap-6">
            <a
              href="/"
              onClick={(e) => {
                e.preventDefault()
                onNavigate('/')
              }}
              className="flex items-center gap-3 focus:outline-none"
            >
              <span className="inline-flex h-9 w-9 items-center justify-center rounded-lg bg-slate-900 text-sm font-semibold text-white">
                IG
              </span>
              <div>
                <span className="block text-base font-semibold tracking-tight text-slate-900">
                  InvoiceGuard
                </span>
                <span className="block text-xs text-slate-500">
                  City Council Accounts Verification
                </span>
              </div>
            </a>

            <nav aria-label="Primary navigation" className="flex items-center gap-1">
              {navItems.map((item) => (
                <a
                  key={item.path}
                  href={item.path}
                  onClick={(e) => {
                    e.preventDefault()
                    onNavigate(item.path)
                  }}
                  aria-current={isActive(item.path) ? 'page' : undefined}
                  className={`rounded-md px-3 py-1.5 text-sm font-medium transition-colors ${
                    isActive(item.path)
                      ? 'bg-slate-900 text-white'
                      : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                  }`}
                >
                  {item.label}
                </a>
              ))}
            </nav>
          </div>

          <div className="flex items-center gap-2">
            <span className="rounded-full border border-slate-200 bg-slate-100 px-3 py-1 text-xs font-medium text-slate-700">
              Human Review Gate Active · No Auto-Payments
            </span>
          </div>
        </div>
      </header>

      <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-6 sm:px-6 sm:py-8">
        {children}
      </main>
    </div>
  )
}