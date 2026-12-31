// Run against a disposable local database seeded by seed-test-identities.
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { adopt } from '../src/review/review.js'
import { assemble } from '../src/exchange/archive.js'
import { unzipSync } from 'fflate'

const url = 'http://127.0.0.1:' + (process.env.LEGAL_SERVER_PORT || 8080) + '/api/'
const password = process.env.LEGAL_TEST_PASSWORD
assert.ok(password,'Set LEGAL_TEST_PASSWORD to the seeded password')
const uid = () => randomUUID()
const deadline = new Date(Date.now()+86400000).toISOString()
const title = '劳务合同-' + uid().slice(0,8)
const text = '甲已交货。乙应付款。'
const base = { elements:[{id:'p1',seq:1,start:0,end:5,code:'SF',sub:null},
    {id:'p2',seq:2,start:5,end:10,code:'SM',sub:null}],
  relations:[{ relationId:'r1',kind:'S',args:['p1','p2'].map(id => ({ op:'proposition',id })) }] }

async function login(user,domain='formal') {
  const res = await fetch(url + domain+'/sessions',{method:'POST',headers:{'Content-Type':'application/json'},
    body:JSON.stringify({ email:user+'@test.local',password })})
  assert.equal(res.status,200,'login '+user)
  const cookie = res.headers.get('set-cookie').split(';')[0]
  return async (path,body,method=body?'POST':'GET',expected) => {
    const form = body instanceof FormData
    const response = await fetch(url + domain + '/' + path,{method,
      headers:form ? {cookie} : {cookie,'Content-Type':'application/json'},body:body == null ? undefined : form ? body : JSON.stringify(body)})
    if (response.headers.get('Content-Type')?.startsWith('application/zip')) return new Uint8Array(await response.arrayBuffer())
    const result = await response.json()
    if (expected) {
      assert.equal(response.status,expected,method+' '+path+' '+JSON.stringify(result).slice(0,220))
      return result
    }
    assert.ok(response.ok && result.ok,method+' '+path+' '+JSON.stringify(result).slice(0,300))
    return result.data
  }
}
async function createDoc(api,prefix) {
  const p=await api(prefix+'previews',{text})
  const d=await api(prefix+'documents',{...p,title,kind:'判决书'})
  assert.equal(d.text,text)
  return d
}

async function teaching() {
  const teacher=await login('teacher','teaching')
  const student=await login('stu1','teaching')
  const second=await login('stu2','teaching')
  const group=await teacher('classes',{name:title})
  const c='classes/'+group.id+'/'
  await second(c+'documents',null,'GET',403)
  for (const api of [student,second]) await api('memberships',{classCode:group.classCode})
  await student(c+'members',null,'GET',403)
  const d=await createDoc(teacher,c)
  const answer='workspaces/answer/'+d.revisionId
  await student(c+answer,null,'GET',403)
  const standard=await teacher(c+answer)
  const a={...standard.snapshot,...base}
  await teacher(c+answer+'/draft',{expectedRev:0,snapshot:a,layout:{},requestId:uid()},'PUT')
  await teacher(c+'revisions/'+d.revisionId+'/answers',{draftRev:1,requestId:uid()})
  const published=await teacher(c+'exercises',{name:title,deadline,autoPublish:false,items:[{revisionId:d.revisionId}],requestId:uid()})
  const ex=c+'exercises/'+published.exerciseId
  const key=published.items[0].exerciseItemId
  const work=c+'workspaces/exercise/'+key
  const item=c+'exercise-items/'+key
  const trial=await teacher(work)
  assert.deepEqual(trial.snapshot.elements,[])
  assert.equal((await teacher(c+'exercise-items'))[0].submitted,false)
  await teacher(work+'/draft',{expectedRev:0,snapshot:{...trial.snapshot,...base,relations:[]},layout:{},requestId:uid()},'PUT')
  await teacher(item+'/submissions',{draftRev:1,requestId:uid()})
  assert.equal((await teacher(c+'exercise-items'))[0].submitted,true)
  assert.equal((await teacher(c+answer)).snapshot.relations.length,1)
  const s=await student(work)
  assert.deepEqual(s.snapshot.elements,[])
  const save={expectedRev:0,snapshot:{...s.snapshot,...base},layout:{},requestId:uid()}
  assert.equal((await student(work+'/draft',save,'PUT')).draftRev,1)
  assert.equal((await student(work+'/draft',save,'PUT')).draftRev,1)
  await student(work+'/draft',{...save,requestId:uid()},'PUT',409)
  const submit={draftRev:1,requestId:uid()}
  assert.equal((await student(item+'/submissions',submit)).attemptNo,1)
  assert.equal((await student(item+'/submissions',submit)).attemptNo,1)
  assert.equal((await student(item+'/submissions',{...submit,requestId:uid()})).attemptNo,2)
  assert.equal((await student(item+'/feedback')).answer,undefined)
  const retry=c+'workspaces/retry/'+key
  await student(retry,null,'GET',403)
  await teacher(ex+'/publish',{requestId:uid()})
  await student(item+'/submissions',{draftRev:1,requestId:uid()},'POST',422)
  await second(retry,null,'GET',403)
  await teacher(retry,null,'GET',403)
  const revision=await student(retry)
  assert.equal(revision.snapshot.relations.length,1)
  assert.equal(revision.draftRev,0)
  await student(retry+'/draft',{...save,requestId:uid(),snapshot:{...revision.snapshot,relations:[]}},'PUT')
  const again={draftRev:1,requestId:uid()}
  assert.equal((await student(item+'/retries',again)).evaluation.similarity,66.7)
  assert.equal((await student(item+'/retries',again)).attemptNo,1)
  const grade=await student(item+'/feedback')
  assert.equal(grade.retry.evaluation.similarity,66.7)
  assert.equal(grade.similarity,100)
  assert.equal(grade.attemptNo,2)
  await teacher(item+'/feedback',null,'GET',403)
  assert.equal((await second(item+'/feedback')).answer,undefined)
  assert.equal((await student(item+'/feedback')).similarity,100)
  await teacher(c+answer+'/draft',{expectedRev:1,snapshot:{...a,relations:[]},layout:{},requestId:uid()},'PUT')
  await teacher(c+'revisions/'+d.revisionId+'/answers',{draftRev:2,requestId:uid()})
  assert.equal((await student(item+'/feedback')).similarity,100)
  const stats=await teacher(ex+'/statistics')
  assert.deepEqual([stats.totalCount,stats.completedCount,stats.average],[2,1,100])
  await student(ex+'/statistics',null,'GET',403)
  await teacher(ex+'/close',{requestId:uid()})
  await student(item+'/submissions',{draftRev:1,requestId:uid()},'POST',422)
  assert.deepEqual((await student(work)).allowedActions,[])
  const extra=await createDoc(teacher,c)
  const automatic=await teacher(c+'exercises',{name:title+'-自动',deadline,autoPublish:true,items:[{revisionId:d.revisionId},{revisionId:extra.revisionId}],requestId:uid()})
  const setting=c+'exercises/'+automatic.exerciseId
  const config={name:title+'-调整',deadline:new Date(Date.now()+3500).toISOString(),autoPublish:true,
    items:[{revisionId:d.revisionId}],expectedRev:automatic.revision,requestId:uid()}
  const adjusted=await teacher(setting,config,'PUT')
  const hidden=automatic.items.find(i=>i.revisionId===extra.revisionId)
  await second(c+'workspaces/exercise/'+hidden.exerciseItemId,null,'GET',404)
  await teacher(setting,{...config,requestId:uid()},'PUT',409)
  const timed=adjusted.items[0].exerciseItemId
  const target=c+'workspaces/exercise/'+timed
  await student(target+'/draft',{...save,snapshot:{...save.snapshot,scopeId:timed},requestId:uid()},'PUT')
  await student(c+'exercise-items/'+timed+'/submissions',{requestId:uid(),draftRev:1})
  const feedback=c+'exercise-items/'+timed+'/feedback'
  assert.equal((await student(feedback)).published,false)
  await new Promise(resolve=>setTimeout(resolve,Math.max(0,Date.parse(config.deadline)-Date.now()+150)))
  const limit=Date.now()+35000
  while (!(await student(feedback)).published && Date.now()<limit) {
    await new Promise(resolve=>setTimeout(resolve,500))
  }
  assert.equal((await student(feedback)).published,true)
  assert.equal((await second(feedback)).answer,undefined)
  await student(target+'/draft',{...save,requestId:uid()},'PUT',422)
  console.log('Teaching passed',group.id)
}

async function formal() {
  const [admin,first,second,curator] = await Promise.all(['admin','ann1','ann2','cur1'].map(u => login(u)))
  const g='teams/team-a/'
  const doc=await createDoc(admin,g)
  await first(g+'documents',null,'GET',403)
  const input={name:title,guideVersion:'v1.2',deadline,curatorIds:['u-cur1'],defaultCuratorId:'u-cur1',
    items:[{revisionId:doc.revisionId,annotatorIds:['u-ann1','u-ann2']}],requestId:uid()}
  const task=await admin(g+'tasks',input)
  assert.equal((await admin(g+'tasks',input)).taskId,task.taskId)
  const {taskItemId,assignments}=task.items[0]
  const item=g+'task-items/'+taskItemId
  await admin(g+'tasks/'+task.taskId+'/start',{requestId:uid()})
  const users=[first,second]
  const ids=users.map((_,i)=>assignments.find(a=>a.userId==='u-ann'+(i+1)).assignmentId)
  const works=ids.map(id=>g+'workspaces/annotation/'+id)
  await first(works[1],null,'GET',403)
  const replay=await admin(g+'tasks',{...input,name:title+'-回导',requestId:uid()})
  await admin(g+'tasks/'+replay.taskId+'/start',{requestId:uid()})
  const destination=g+'workspaces/annotation/'+replay.items[0].assignments.find(a=>a.userId==='u-ann1').assignmentId
  const revise=await admin(g+'documents/'+doc.documentId,{...doc,text:'改。',reasonStart:0,reasonEnd:2},'PUT')
  assert.notEqual(revise.revisionId,doc.revisionId)
  assert.equal((await first(works[0])).document.text,text)
  assert.equal((await admin(g+'documents/'+doc.documentId,null,'DELETE')).status,'ARCHIVED')
  for (const [round,phase] of ['CUT','CUT','ELEMENT','RELATION'].entries()) {
    for (const [i,api] of users.entries()) {
      const work=await api(works[i])
      assert.equal(work.phase,phase)
      if (round===1) assert.equal(work.returnReason,'请重新核对断句')
      let snapshot=work.snapshot
      if (phase==='CUT') snapshot.elements=base.elements.map(e=>({...e,seq:null,code:null}))
      if (phase==='ELEMENT') snapshot.elements=base.elements
      if (phase==='RELATION') {
        snapshot.relations=base.relations
        if (!i) {
          const bad=await api(works[i]+'/draft',{snapshot:{...snapshot,relations:[{...base.relations[0],kind:'M'}]},
            expectedRev:work.draftRev,phaseContext:work.phaseContext,layout:{},requestId:uid()},'PUT')
          const failure=await api(g+'assignments/'+ids[i]+'/submissions',{draftRev:bad.draftRev,requestId:uid()},'POST',422)
          assert.equal(failure.issues[0].reason,'EXPECTED_GENERAL')
          work.draftRev=bad.draftRev
        }
      }
      const put={expectedRev:work.draftRev,phaseContext:work.phaseContext,snapshot,layout:{},requestId:uid()}
      const saved=await api(works[i]+'/draft',put,'PUT')
      assert.equal(saved.draftRev,work.draftRev+1)
      assert.equal((await api(works[i]+'/draft',put,'PUT')).draftRev,saved.draftRev)
      if (phase==='RELATION') {
        const submit={draftRev:saved.draftRev,requestId:uid()}
        const path=g+'assignments/'+ids[i]+'/submissions'
        const receipt=await api(path,submit)
        assert.equal((await api(path,submit)).submissionId,receipt.submissionId)
        assert.deepEqual((await api(works[i])).allowedActions,['VIEW'])
      } else {
        await api(g+'assignments/'+ids[i]+'/phase-submissions',{phase,draftRev:saved.draftRev,requestId:uid()})
        if (!i) assert.equal((await curator(item+'/phase-review?phase='+phase)).candidates.length,0)
      }
    }
    if (phase!=='RELATION') {
      const view=await curator(item+'/phase-review?phase='+phase)
      assert.equal(view.ready,true)
      const {roundNo,phaseSourceRev}=view.round
      const snapshot={...view.candidates[0].snapshot,scopeId:taskItemId}
      await curator(item+'/phase-review/decisions',{phase,roundNo,phaseSourceRev,decision:round===0?'RETURN':'PASS',
        confirmedSnapshot:round===0?null:snapshot,reason:round===0?'请重新核对断句':'', requestId:uid()})
    }
    console.log(phase,'passed')
  }
  await first(item+'/candidates',null,'GET',403)
  const candidates=await curator(item+'/candidates')
  const path=g+'workspaces/review/'+taskItemId
  const view=await curator(path)
  const merged=adopt(view,candidates.candidates[0].submission)
  const {sourceSetRev}=view
  const save=await curator(path+'/draft',{expectedRev:0,sourceSetRev,...merged,layout:{},requestId:uid()},'PUT')
  const dispute=await curator(item+'/disputes',{sourceSetRev,entryRef:merged.snapshot.elements[0].id,kind:'CORE',
    opinions:[{participantRef:'标注员甲',text:'需要核实类型'}],requestId:uid()})
  const finalize={reviewRev:save.reviewRev,sourceSetRev,requestId:uid()}
  await curator(item+'/final',finalize,'POST',409)
  await curator(item+'/disputes/'+dispute.disputeId+'/resolution',{sourceSetRev,decision:'保留',expertRef:'负责人',reason:'符合指南',requestId:uid()})
  const result=await curator(item+'/final',finalize)
  assert.equal(result.stage,'OUTPUT')
  const record=await admin(g+'exports',{finalIds:[result.finalId],formats:['JSON','CSV','XLSX','SVG','PNG','JPG'],requestId:uid()})
  assert.equal(record.status,'COMPLETED',record.failureReason)
  const archive=await admin(g+'exports/'+record.exportId+'/file')
  const files=unzipSync(archive)
  assert.ok(Object.keys(files).some(name=>name.endsWith('.xlsx')))
  assert.equal(Object.keys(files).filter(name=>name.endsWith('.csv')).length,3)
  await assemble(archive,record,async snapshot=>{
    assert.equal(snapshot.relations[0].kind,'S')
    return new Uint8Array([1])
  })
  const file=Object.keys(files).find(n=>n.endsWith('.json') && n!=='manifest.json' && !n.endsWith('-graph-input.json'))
  const target=await first(destination)
  const form=new FormData()
  form.append('file',new Blob([files[file]],{type:'application/json'}),'result.json')
  form.append('expectedRev',String(target.draftRev))
  form.append('phaseContext',target.phaseContext)
  form.append('requestId',uid())
  const imported=await first(destination+'/imports',form)
  assert.equal(imported.draftRev,1)
  const cut=(await first(destination)).snapshot
  assert.deepEqual(cut.elements.map(e=>[e.start,e.end,e.code??null,e.seq??null]),[[0,5,null,null],[5,10,null,null]])
  assert.deepEqual(cut.relations,[])
  console.log('Formal and JSON reimport passed',result.finalId)
}

if (process.argv[2]!=='formal') await teaching()
if (process.argv[2]!=='teaching') await formal()
