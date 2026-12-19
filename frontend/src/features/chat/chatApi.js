const root = '/api/v1/conversations'

export function conversationApi(client) {
  return {
    async list(page, status, signal) {
      const { data } = await client.get(root, { params: { page, status }, signal })
      return data
    },
    async create() {
      const { data } = await client.post(root, {})
      return data
    },
    async get(id, signal) {
      const { data } = await client.get(root + '/' + id, { signal })
      return data
    },
    async history(id, cursor, signal) {
      const { data } = await client.get(root + '/' + id + '/messages', {
        params: cursor ? { cursor } : {}, signal,
      })
      return data
    },
    async update(id, change) {
      const { data } = await client.patch(root + '/' + id, change)
      return data
    },
    async remove(id) {
      await client.delete(root + '/' + id)
    },
    async send(id, content, key) {
      const { data } = await client.post(root + '/' + id + '/messages', { content }, {
        headers: { 'Idempotency-Key': key },
        timeout: 105000,
      })
      return data
    },
    async analysis(id, signal) {
      const { data } = await client.get(root + '/' + id + '/analysis', { signal })
      return data
    },
    async requestAnalysis(id) {
      const { data } = await client.post(root + '/' + id + '/analysis')
      return data
    },
  }
}
