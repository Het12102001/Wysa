const root = '/api/v1/notifications'
export const notificationsPath = '/notifications'
export const notificationChanged = 'mindreflect-notifications-changed'

export function refreshNotifications() {
  window.dispatchEvent(new Event(notificationChanged))
}

export function notificationApi(client) {
  return {
    list: (page, size, signal) => client.get(root, { params: { page, size }, signal }).then(({ data }) => data),
    count: (signal) => client.get(root + '/unread-count', { signal }).then(({ data }) => data.count),
    read: (id) => client.patch(root + '/' + id + '/read'),
    readAll: () => client.patch(root + '/read-all'),
    open: (id, channel) => client.post(root + '/' + id + '/open', { channel }).then(({ data }) => data),
    attributed: (id, channel, reportId) => client.post(root + '/' + id + '/report-opened', { channel, reportId }),
    preferences: (signal) => client.get(root + '/preferences', { signal }).then(({ data }) => data),
    savePreferences: (values) => client.put(root + '/preferences', values).then(({ data }) => data),
  }
}

export function notificationDestination({ cadence, periodStart, reportId }) {
  const weekly = cadence === 'WEEKLY'
  const path = weekly ? '/reports/weekly' : '/reports/monthly'
  if (reportId) return path + '/' + reportId
  return path + (weekly ? '?weekStart=' + periodStart : '?month=' + periodStart.slice(0, 7))
}

const idPattern = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i
export function emailNotification(params) {
  const id = params.get('open')
  return params.get('channel') === 'email' && idPattern.test(id ?? '') ? id : null
}

export function notificationReturn(path, query = '', hash = '') {
  if (path === '/settings' && ['#notification-preferences', '#email-verification'].includes(hash)) return '/settings' + hash
  if (path !== notificationsPath) return null
  const id = emailNotification(new URLSearchParams(query))
  return id ? notificationsPath + '?open=' + id + '&channel=email' : notificationsPath
}
