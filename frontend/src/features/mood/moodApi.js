const root = '/api/v1/moods'

function checkToday(data) {
  if (typeof data?.entryDate !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(data.entryDate)
      || !Number.isFinite(Date.parse(data.entryDate)) || typeof data.timezone !== 'string' || !Object.hasOwn(data, 'entry')) {
    throw new Error('Invalid daily check-in response')
  }
  return data
}

export function moodApi(client) {
  return {
    async today(signal) {
      const { data } = await client.get(root + '/today', { signal })
      return checkToday(data)
    },
    async save(moodScore, note) {
      const { data } = await client.put(root + '/today', { moodScore, note })
      return checkToday(data)
    },
    async summary(from, to, signal) {
      const { data } = await client.get(root + '/summary', { params: { from, to }, signal })
      return data
    },
    async history(params, signal) {
      const { data } = await client.get(root, { params, signal })
      return data
    },
    async remove(id) {
      await client.delete(root + '/' + id)
    },
  }
}
