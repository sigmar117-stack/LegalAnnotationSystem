async function request(path, method, body) {
  const response = await fetch('/api/' + path, {
    method,
    headers: body ? { 'Content-Type': 'application/json' } : {},
    body: JSON.stringify(body),
  })

  if (response.status === 204) return
  if (response.status >= 500) throw new Error('服务暂时不可用，请稍后再试。')

  const result = await response.json()
  if (!response.ok) {
    const error = new Error(result.message)
    error.status = response.status
    throw error
  }
  return result.data
}

export function login(system, email, password) {
  return request(system + '/sessions', 'POST', { email, password })
}

export async function currentSession(system) {
  try {
    return await request(system + '/sessions/current', 'GET')
  } catch (error) {
    if (error.status === 401) return null
    throw error
  }
}

export function logout(system) {
  return request(system + '/sessions/current', 'DELETE')
}

export function register(form) {
  return request('formal/registrations', 'POST', form)
}
