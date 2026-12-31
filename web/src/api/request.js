import { newId } from '../id.js'

export function writeOutcomeUnknown(error) {
  const { status } = error
  return !status || status >= 500 || [401, 408, 429].includes(status)
}

export function retryableWrite() {
  const pending = new Map()
  return async (path, method, body = {}) => {
    const payload = JSON.stringify(body)
    const key = method + ' ' + path
    const previous = pending.get(key)
    const operation = previous?.payload === payload ? previous : { payload, requestId: newId() }
    pending.set(key, operation)
    const result = await request(path, method, { ...JSON.parse(payload), requestId: operation.requestId })
    if (pending.get(key) === operation) pending.delete(key)
    return result
  }
}

export async function request(path, method = 'GET', body) {
  const upload = body instanceof FormData
  const response = await fetch('/api/' + path, {
    method,
    headers: body && !upload ? { 'Content-Type': 'application/json' } : {},
    body: upload ? body : JSON.stringify(body),
  })

  if (response.status === 204) return
  if (response.status >= 500) throw new Error('服务暂时不可用，请稍后再试。')

  const result = await response.json()
  if (!response.ok) {
    const error = new Error(result.message)
    error.status = response.status
    error.code = result.code
    error.currentRev = result.currentRev
    error.issues = result.issues
    throw error
  }
  return result.data
}
