import { test } from 'node:test'
import assert from 'node:assert/strict'
import { exampleTasks } from '../src/demo/cases.js'
import { addMark, removeMark, segments, exportTask } from '../src/demo/annotations.js'

test('相邻标注可并存，重叠选区不覆盖原标注，导出位置对应原文', () => {
  const task = exampleTasks()[0]
  assert.ok(addMark(task, { line: 4, start: 4, end: 12 }, 'SF'))
  assert.ok(addMark(task, { line: 4, start: 0, end: 4 }, 'SM'))
  assert.equal(addMark(task, { line: 4, start: 2, end: 8 }, 'GF'), false)
  assert.equal(segments(task, 4).map(s => s.text).join(''), task.lines[4])
  const { text, propositions } = exportTask(task)
  const last = propositions.at(-1)
  assert.equal(text.slice(last.start, last.end), task.lines[4].slice(4, 12))
  assert.equal(propositions[1].code, 'SM')
  assert.equal(propositions[1].sub, 'SM-C')
})

test('删除前面的命题后关系自动重排，删除关联命题后移除对应关系', () => {
  const task = exampleTasks()[0]
  assert.equal(exportTask(task).relations[0].label, 'S(J(P2, P3), P4)')
  removeMark(task, task.marks[0])
  assert.equal(exportTask(task).relations[0].label, 'S(J(P1, P2), P3)')
  removeMark(task, task.marks[1])
  assert.deepEqual(exportTask(task).relations, [])
})
