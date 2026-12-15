import '@testing-library/jest-dom/vitest'
import { cleanup, configure } from '@testing-library/react'
import { afterEach } from 'vitest'

// Route components are code-split (React.lazy): under parallel test load the
// dynamic import (Dashboard pulls in Recharts) can take longer than the
// default 1s findBy budget.
configure({ asyncUtilTimeout: 5000 })

// vitest runs with globals: false, so Testing Library cannot register its
// own cleanup hook — do it explicitly.
afterEach(() => {
  cleanup()
})
