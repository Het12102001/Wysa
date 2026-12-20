const root = '/api/v1/admin'

export function adminApi(client) {
  const get = (path, params, signal) => client.get(root + path, { params, signal }).then(response => response.data)
  return {
    overview: (params, signal) => get('/overview', params, signal),
    analytics: (section, params, signal) => get('/analytics/' + section, params, signal),
    users: (params, signal) => get('/users', params, signal),
    user: (id, signal) => get('/users/' + id, undefined, signal),
    changeStatus: (id, request) => client.patch(root + '/users/' + id + '/status', request).then(response => response.data),
    health: signal => get('/system-health', undefined, signal),
    audit: (page, signal) => get('/audit-history', { page }, signal),
  }
}
