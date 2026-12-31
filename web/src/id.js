// 校内局域网可能用 HTTP 访问，getRandomValues 在这种情况下也能使用。
export function newId() {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  return Array.from(bytes, n => n.toString(16).padStart(2, '0')).join('')
}
