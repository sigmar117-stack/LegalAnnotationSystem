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
