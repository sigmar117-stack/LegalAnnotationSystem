<template>
  <section aria-labelledby="entry-title">
    <h1 id="entry-title">选择系统</h1>
    <div class="entries">
      <RouterLink to="/formal" class="entry formal">
        <span class="number">01 / 研究团体</span>
        <h2>标注系统</h2>
        <p>分配裁判文书，独立标注论证结构，比对各份标注并确认定稿。</p>
        <span class="enter">进入标注系统 <span aria-hidden="true">→</span></span>
      </RouterLink>
      <RouterLink to="/teaching" class="entry">
        <span class="number">02 / 教师与学生</span>
        <h2>教学系统</h2>
        <p>在班级中布置或完成练习，提交后对照已公布的答案，查看相似率。</p>
        <span class="enter">进入教学系统 <span aria-hidden="true">→</span></span>
      </RouterLink>
    </div>
  </section>
</template>
