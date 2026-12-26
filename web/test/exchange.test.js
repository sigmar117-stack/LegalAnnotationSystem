import test from 'node:test'
import assert from 'node:assert/strict'
import { unzipSync, zipSync, strToU8, strFromU8 } from 'fflate'
import { assemble, digest } from '../src/exchange/archive.js'

function archive(hash) {
  const input = strToU8(JSON.stringify({ final_id:'F', revision_id:'R', snapshot:{ relations:[{ relation_id:'r1' }] } }))
  const file = {name:'final-F-graph-input.json',sha256:hash || digest(input),bytes:input.length}
  const manifest = { export_id:'EX',items:[{ final_id:'F',revision_id:'R',files:[file],graph_input_sha256:file.sha256,
    web_files:[{ name:'final-F.svg',format:'SVG',graph_input_sha256:file.sha256 }] }] }
  const bytes = zipSync({'manifest.json':strToU8(JSON.stringify(manifest)),[file.name]:input})
  return [bytes,{exportId:'EX',archiveSha256:digest(bytes)}]
}

test('图示仅采用归档内的冻结输入，保留原清单并记录图片校验值',async () => {
  const [zip,record] = archive()
  const result = await assemble(zip,record,async (snapshot,format) => {
    assert.equal(snapshot.relations[0].relationId,'r1')
    assert.equal(format,'SVG')
    return strToU8('<svg/>')
  })
  const files = unzipSync(result)
  assert.deepEqual(files['manifest.json'],unzipSync(zip)['manifest.json'])
  assert.equal(JSON.parse(strFromU8(files['images.json']))[0].sha256,digest(files['final-F.svg']))
})

test('文件或归档校验不一致时停止合包',async () => {
  await assert.rejects(assemble(...archive('incorrect')), /文件校验失败/)
  const [zip,record] = archive()
  zip[0] ^= 1
  await assert.rejects(assemble(zip,record), /归档校验失败/)
})
