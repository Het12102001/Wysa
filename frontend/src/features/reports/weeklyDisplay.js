import { formatDate } from '../mood/moodDisplay.js'

export const weeklyStatus = {
  NOT_GENERATED: 'Create your weekly reflection',
  PROCESSING: 'Your reflection is being prepared',
  COMPLETED: 'Your weekly reflection is ready',
  PARTIAL: 'Your week at a glance is ready',
  INSUFFICIENT_DATA: 'A little more information is needed',
  STALE: 'Your source data has changed',
  FAILED: 'The reflection could not be prepared',
  CONSENT_REQUIRED: 'Review your privacy choices',
}

export function formatWeek(period) {
  return formatDate(period.start, { month: 'short', day: 'numeric' }) + ' – ' + formatDate(period.end)
}
