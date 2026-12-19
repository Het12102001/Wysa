export const weeklyPath = '/reports/weekly'
const root = '/api/v1' + weeklyPath

export function weeklyApi(client) {
  return {
    async availability(signal) {
      const { data } = await client.get(root + '/availability', { signal })
      if (!data?.period?.start || !data.status) throw new Error('Unexpected weekly report availability')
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
    async generate() {
      const { data } = await client.post(root + '/generate')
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
