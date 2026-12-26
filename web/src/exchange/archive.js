import { strFromU8, strToU8, unzipSync, zipSync } from 'fflate'
import { sha256 } from '@noble/hashes/sha2.js'
import { bytesToHex } from '@noble/hashes/utils.js'

export const digest = bytes => bytesToHex(sha256(bytes))

export async function assemble(bytes, record, render) {
  if (digest(bytes) !== record.archiveSha256) throw Error('归档校验失败，请重新下载。')
  const files = unzipSync(bytes)
  const manifest = JSON.parse(strFromU8(files['manifest.json']))
  if (manifest.export_id !== record.exportId) throw Error('归档与导出记录不符。')
  const images = []
  for (const item of manifest.items) {
    for (const file of item.files) {
      const content = files[file.name]
      if (content?.length !== file.bytes || digest(content) !== file.sha256)
        throw Error('文件校验失败 · ' + file.name)
    }
    if (!item.web_files.length) continue
    const input = item.files.find(f => f.name.endsWith('-graph-input.json'))
    if (input?.sha256 !== item.graph_input_sha256) throw Error('图示输入校验失败。')
    const graph = JSON.parse(strFromU8(files[input.name]))
    if (graph.final_id !== item.final_id || graph.revision_id !== item.revision_id) throw Error('图示与定稿版本不符。')
    const snapshot = graph.snapshot
    snapshot.relations = snapshot.relations.map(r => ({ ...r, relationId:r.relation_id }))
    for (const f of item.web_files) {
      if (f.graph_input_sha256 !== input.sha256) throw Error('图示清单版本不符。')
      const content = await render(snapshot, f.format)
      files[f.name] = content
      images.push({ name:f.name, sha256:digest(content), final_id:item.final_id, graph_input_sha256:input.sha256 })
    }
  }
  if (!images.length) return bytes
  files['images.json'] = strToU8(JSON.stringify(images,null,2))
  return zipSync(files,{level:1})
}
