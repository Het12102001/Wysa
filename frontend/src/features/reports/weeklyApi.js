export const weeklyPath = '/reports/weekly'
export const monthlyPath = '/reports/monthly'

export function weeklyApi(client) { return reportApi(client, weeklyPath) }

export function monthlyApi(client) { return reportApi(client, monthlyPath) }

function reportApi(client, path) {
  const root = '/api/v1' + path
  const period = path === weeklyPath ? 'weekStart' : 'month'
  return {
    async availability(signal, start) {
      const { data } = await client.get(root + '/availability', { signal, params: start ? { [period]: start } : undefined })
      if (!data?.period?.start || !data.status) throw new Error('Unexpected report availability')
      return data
    },
    async history(page, signal) {
      const { data } = await client.get(root, { signal, params: { page } })
      return data
    },
    async detail(id, signal) {
      const { data } = await client.get(root + '/' + id, { signal })
      return data
    },
    async generate(start) {
      const { data } = await client.post(root + '/generate', start ? { [period]: start } : undefined)
      return data
    },
    async retry(id) {
      const { data } = await client.post(root + '/' + id + '/retry')
      return data
    },
    async feedback(id, values) {
      const { data } = await client.put(root + '/' + id + '/feedback', values)
      return data
    },
    async event(id, type) {
      await client.post(root + '/' + id + '/events', { type })
    },
  }
}
