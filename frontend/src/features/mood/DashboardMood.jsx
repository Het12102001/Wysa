import { useMemo } from 'react'
import { useAuth } from '../auth/AuthProvider.jsx'
import MoodCheckIn from './MoodCheckIn.jsx'
import { moodApi } from './moodApi.js'
import useMoodResource from './useMoodResource.js'

export default function DashboardMood() {
  const { client } = useAuth()
  const api = useMemo(() => moodApi(client), [client])
  const today = useMoodResource(api.today)
  return <MoodCheckIn resource={today} api={api} compact />
}
