import { createApp } from 'vue'
import ArgumentGraph from '../workbench/ArgumentGraph.vue'
import { expand } from '../workbench/relations.js'

export async function render(snapshot, format) {
  const root = document.createElement('div')
  const app = createApp(ArgumentGraph, { elements:snapshot.elements, relations:expand(snapshot), editable:false })
  app.mount(root)
  const svg = root.querySelector('.board svg')
  svg.querySelectorAll('[data-node]').forEach(n => n.removeAttribute('data-node'))
  const text = new XMLSerializer().serializeToString(svg)
  app.unmount()
  if (format === 'SVG') return new TextEncoder().encode(text)
  const url = URL.createObjectURL(new Blob([text],{ type:'image/svg+xml' }))
  try {
    const img = new Image()
    img.src = url
    await img.decode()
    const canvas = document.createElement('canvas')
    canvas.width = img.naturalWidth * 2
    canvas.height = img.naturalHeight * 2
    const ctx = canvas.getContext('2d')
    ctx.fillStyle = 'white'
    ctx.fillRect(0,0,canvas.width,canvas.height)
    ctx.drawImage(img,0,0,canvas.width,canvas.height)
    const blob = await new Promise(resolve => canvas.toBlob(resolve,format === 'JPG' ? 'image/jpeg' : 'image/png',0.95))
    if (!blob) throw Error('图示超出浏览器位图尺寸限制，请改选 SVG。')
    return new Uint8Array(await blob.arrayBuffer())
  } finally { URL.revokeObjectURL(url) }
}
