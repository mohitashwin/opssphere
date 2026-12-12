function App() {
  return (
    <div className="min-h-screen bg-slate-50 text-slate-900">
      <header className="border-b border-slate-200 bg-white">
        <div className="mx-auto flex h-14 max-w-6xl items-center px-4">
          <span className="text-lg font-semibold tracking-tight">OpsSphere</span>
          <span className="ml-3 text-sm text-slate-500">
            Enterprise IT Service &amp; Incident Management
          </span>
        </div>
      </header>
      <main className="mx-auto max-w-6xl px-4 py-10">
        <h1 className="text-2xl font-semibold">Dashboard</h1>
        <p className="mt-2 max-w-prose text-sm text-slate-600">
          Sign-in and ticket management screens are implemented in the next
          milestones. This shell establishes the application layout, typography
          and styling foundation.
        </p>
      </main>
    </div>
  )
}

export default App
