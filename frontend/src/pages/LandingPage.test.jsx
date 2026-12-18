import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { checkBackendHealth } from '../services/health.js'
import LandingPage from './LandingPage.jsx'

vi.mock('../services/health.js', () => ({ checkBackendHealth: vi.fn() }))

function renderLandingPage() {
  return render(<MemoryRouter><LandingPage /></MemoryRouter>)
}

describe('LandingPage backend connectivity', () => {
  beforeEach(() => {
    vi.resetAllMocks()
  })

  it('shows checking until the backend reports that it is healthy', async () => {
    checkBackendHealth.mockResolvedValue(true)
    renderLandingPage()

    expect(screen.getByRole('status')).toHaveTextContent('Checking backend connection')
    expect(await screen.findByText('Backend connected')).toBeVisible()
    expect(screen.queryByRole('button')).toBeNull()
  })

  it('shows unavailable when the backend reports it is down', async () => {
    checkBackendHealth.mockResolvedValue(false)
    renderLandingPage()

    expect(await screen.findByText('Backend unavailable')).toBeVisible()
    expect(screen.getByRole('button', { name: 'Retry connection' })).toBeEnabled()
  })

  it('checks the backend again after a failed request and a retry', async () => {
    checkBackendHealth.mockRejectedValueOnce(new Error('Network error')).mockResolvedValueOnce(true)
    renderLandingPage()

    const retry = await screen.findByRole('button', { name: 'Retry connection' })
    await userEvent.click(retry)

    expect(await screen.findByText('Backend connected')).toBeVisible()
    expect(checkBackendHealth).toHaveBeenCalledTimes(2)
  })
})
