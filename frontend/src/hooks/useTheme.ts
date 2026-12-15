import { createContext, useContext } from 'react'

export type Theme = 'light' | 'dark'

export interface ThemeContextValue {
  theme: Theme
  toggle: () => void
}

export const ThemeContext = createContext<ThemeContextValue | null>(null)

export function readTheme(): Theme {
  try {
    const stored = localStorage.getItem('opssphere-theme')
    if (stored === 'dark' || stored === 'light') return stored
  } catch {
    // storage unavailable (private mode) — fall back to light
  }
  return 'light'
}

export function useTheme(): ThemeContextValue {
  const ctx = useContext(ThemeContext)
  if (!ctx) throw new Error('useTheme must be used within ThemeProvider')
  return ctx
}
