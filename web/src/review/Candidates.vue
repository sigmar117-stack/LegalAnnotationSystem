<script setup>
import { computed } from 'vue'
import { label } from '../workbench/model.js'
import { expand, print } from '../workbench/relations.js'
const { candidates, text, staged, highlight } = defineProps({ candidates:Array, text:String, staged:Boolean, highlight:Array })
defineEmits(['adopt'])
const versions = computed(() => candidates.map(c => {
  const submission = staged ? c : c.submission
  return { submission, relations:expand(submission.snapshot), author:c.userId || c.assignmentId }
}))
function flagged(submission,id) {
  return highlight?.some(e => e.submissionId === submission.id && e.entryId === id)
}
</script>
<template>
  <div class="versions-grid">
    <section class="box" v-for="{ submission,author,relations } in versions" :key="submission.id">
      <div class="box-head row"><span :title="author">{{ author }} · r{{ submission.draftRev }}</span>
        <button class="link" @click="$emit('adopt',submission)">{{ staged ? '用作统一稿' : '采纳全稿' }}</button>
      </div>
      <div class="entries">
        <div v-for="e in submission.snapshot.elements" :key="e.id" :class="{ flagged: flagged(submission,e.id) }">
          <div><code>{{ e.seq ? 'P'+e.seq : '' }} {{ label(e) }} [{{ e.start }}, {{ e.end }})</code> {{ text.slice(e.start,e.end) }}</div>
          <button v-if="!staged" class="link" @click="$emit('adopt',submission,e.id)">采纳</button>
        </div>
        <div v-for="r in relations" :key="r.id" :class="{ flagged: flagged(submission,r.id) }">
          <code>{{ print(r.tree) }}</code><button v-if="!staged" class="link" @click="$emit('adopt',submission,r.id)">采纳</button>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.versions-grid { display:grid; grid-auto-flow:column; grid-auto-columns:minmax(min(320px,90%),1fr); gap:12px; overflow:auto; }
.entries { max-height:260px; overflow:auto; }
.entries > div { display:flex; justify-content:space-between; gap:8px; align-items:start; border-top:1px solid var(--subtle); padding:10px 14px; overflow-wrap:anywhere; }
.flagged { background:#fff8c5; }
.link { white-space:nowrap; }
.box-head span { overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
</style>
