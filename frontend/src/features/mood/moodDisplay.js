import { Annoyed, Frown, Laugh, Meh, Smile } from 'lucide-react'

export const moods = [
  { score: 1, key: 'VERY_LOW', label: 'Very low', Icon: Frown },
  { score: 2, key: 'LOW', label: 'Low', Icon: Annoyed },
  { score: 3, key: 'NEUTRAL', label: 'Neutral', Icon: Meh },
  { score: 4, key: 'GOOD', label: 'Good', Icon: Smile },
  { score: 5, key: 'VERY_GOOD', label: 'Very good', Icon: Laugh },
]

export function moodAt(score) {
  return moods[score - 1]
}

export function dateValue(iso) {
  return new Date(iso + 'T00:00:00Z')
}

export function formatDate(iso, options = { month: 'short', day: 'numeric', year: 'numeric' }) {
  return new Intl.DateTimeFormat('en', { ...options, timeZone: 'UTC' }).format(dateValue(iso))
}

export function offsetDate(iso, days) {
  const date = dateValue(iso)
  date.setUTCDate(date.getUTCDate() + days)
  return date.toISOString().slice(0, 10)
}

export function offsetMonth(monthStart, months) {
  const date = dateValue(monthStart)
  date.setUTCMonth(date.getUTCMonth() + months)
  return date.toISOString().slice(0, 10)
}
