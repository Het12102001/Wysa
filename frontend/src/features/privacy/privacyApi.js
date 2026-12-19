export const privacyPaths = {
  profile: '/api/v1/users/me',
  preferences: '/api/v1/users/me/preferences',
  consents: '/api/v1/users/me/consents',
}

export async function getConsent(client, signal) {
  const { data } = await client.get(privacyPaths.consents, { signal })
  return data
}

export async function saveConsent(client, consentType, granted, policyVersion) {
  const { data } = await client.post(privacyPaths.consents, { consentType, granted, policyVersion })
  return data
}

export async function savePreferences(client, preferences) {
  const { data } = await client.put(privacyPaths.preferences, preferences)
  return data
}

export async function saveTimezone(client, timezone) {
  const { data } = await client.patch(privacyPaths.preferences, { timezone })
  return data
}
