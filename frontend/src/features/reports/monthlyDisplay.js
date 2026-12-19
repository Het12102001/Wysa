import { formatDate, offsetMonth } from '../mood/moodDisplay.js'
import { weeklyStatus } from './weeklyDisplay.js'

export const monthlyStatus = {
  ...weeklyStatus,
  NOT_GENERATED: 'Create your monthly reflection',
  COMPLETED: 'Your monthly reflection is ready',
  PARTIAL: 'Your month at a glance is ready',
}
export const formatMonth = (period) => formatDate(period.start, { month: 'long', year: 'numeric' })
export const monthOptions = (latestStart) => Array.from({ length: 12 }, (_, index) => {
  const start = offsetMonth(latestStart, -index)
  return { month: start.slice(0, 7), label: formatMonth({ start }) }
})
