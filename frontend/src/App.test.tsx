import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import App from './App'

describe('App shell', () => {
  it('renders the OpsSphere brand and page heading', () => {
    render(<App />)
    expect(screen.getByText('OpsSphere')).toBeInTheDocument()
    expect(
      screen.getByText('Enterprise IT Service & Incident Management'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { name: 'Dashboard' }),
    ).toBeInTheDocument()
  })
})
