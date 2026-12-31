import { request } from './request.js'

function collection(system) {
  return system === 'formal' ? 'formal/teams' : 'teaching/classes'
}

export function scopePath(system, id) {
  return collection(system) + '/' + encodeURIComponent(id)
}

export function createOrganization(system, name) {
  return request(collection(system), 'POST', { name })
}

export function joinOrganization(system, code) {
  return system === 'formal'
    ? request('formal/teams/join-requests', 'POST', { inviteCode: code })
    : request('teaching/memberships', 'POST', { classCode: code })
}
