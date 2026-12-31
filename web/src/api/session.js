import { request } from './request.js'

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
