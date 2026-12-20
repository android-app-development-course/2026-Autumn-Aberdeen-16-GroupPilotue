// 为模拟器演示准备一个虚构项目（不调用 AI，不消耗额度）。
// 用法：先启动一个空数据目录的后端，再运行 node scripts/demo-seed.js [BASE_URL]
const base = (process.argv[2] || process.env.DEMO_BASE || 'http://127.0.0.1:8080').replace(/\/$/, '')
const password = 'DemoPass123!'
const minute = 60 * 1000
const hour = 60 * minute
const day = 24 * hour

function client(token) {
  async function request(method, path, body) {
    const headers = token ? { authorization: 'Bearer ' + token } : {}
    if (body && !(body instanceof FormData)) {
      headers['content-type'] = 'application/json'
      body = JSON.stringify(body)
    }
    const r = await fetch(base + '/api' + path, { method, body, headers })
    const text = await r.text()
    let value = null
    try { value = text ? JSON.parse(text) : null } catch { value = text }
    if (!r.ok) throw new Error(`${method} ${path} -> ${r.status}: ${text}`)
    return value
  }
  return {
    get: path => request('GET', path),
    post: (path, body = {}) => request('POST', path, body),
    patch: (path, body) => request('PATCH', path, body),
    upload(pid, name, text, previousId) {
      const form = new FormData()
      form.set('file', new Blob([text], { type: 'text/plain;charset=utf-8' }), name)
      if (previousId) form.set('previousId', previousId)
      return request('POST', '/projects/' + pid + '/materials', form)
    },
    async job(id) {
      for (let i = 0; i < 300; i++) {
        const state = await request('GET', '/jobs/' + id)
        if (state.status === 'failed') throw new Error('材料解析失败：' + id)
        if (state.status === 'completed') return state
        await new Promise(resolve => setTimeout(resolve, 200))
      }
      throw new Error('材料解析超时：' + id)
    }
  }
}

async function main() {
  const health = await (await fetch(base + '/health')).json()
  if (health.status !== 'ok') throw new Error('后端未就绪')
  const accounts = await Promise.all(['alicedemo', 'bobdemo'].map(async account => {
    const registered = await client().post('/auth/register', { account, password })
    return { account, password, id: registered.user.id, token: registered.token }
  }))
  const alice = { ...client(accounts[0].token), id: accounts[0].id }
  const bob = { ...client(accounts[1].token), id: accounts[1].id }
  await alice.patch('/me', { displayName: 'Alice（演示组长）', skills: '数据整理、项目管理、需求分析', availability: '每周 8 小时' })
  await bob.patch('/me', { displayName: 'Bob（演示组员）', skills: '分析写作、测试、展示', availability: '每周 10 小时' })

  const course = await alice.post('/courses', { code: 'DEMO2026', term: '2026', name: '交互设计演示课' })
  const project = await alice.post('/projects', {
    name: 'GroupPilot AI 功能演示', courseId: course.id, requireApproval: false
  })
  const url = '/projects/' + project.id
  const invite = await alice.post(url + '/invitations', { account: 'bobdemo' })
  await bob.post(url + '/join', { code: invite.code })

  const upload = async (name, text, previousId) => {
    const created = await alice.upload(project.id, name, text, previousId)
    await alice.job(created.jobId)
    return created
  }
  const assignment = await upload('演示作业要求.txt', [
    '课程作业要求（演示用虚构内容）：',
    '1. 提交一个可运行的原型和一份项目报告。',
    '2. 报告不超过 10 页，必须包含需求分析、测试结果和总结。',
    '3. 截止日期为 2026-12-31。',
    ''
  ].join('\n'))
  const reportV1 = await upload('成果报告（演示）.txt', [
    '第一版成果报告：',
    '项目概述：为课程小组设计一个协作原型，支持任务分工与成果确认。',
    '需求分析：访谈了四位同学，归纳出任务归属不清、贡献难核对两个问题。',
    '初步方案：以任务板展示分工，以材料页收集成果。',
    '目前缺少：测试结果与项目总结。',
    ''
  ].join('\n'))
  const reportV2 = await upload('成果报告（演示）.txt', [
    '第二版成果报告：',
    '项目概述：为课程小组设计一个协作原型，支持任务分工、成果确认与贡献核对。',
    '需求分析：访谈了四位同学，归纳出任务归属不清、贡献难核对两个问题，并补充了证据可追溯需求。',
    '初步方案：以任务板展示分工，以材料页收集成果，并记录每次上传的版本与确认状态。',
    '测试结果：邀请三位同学完成登录、上传、确认三个流程，三人均能独立完成。',
    '项目总结：原型达到预期目标，后续将优化移动端体验，并补充更多测试场景。',
    ''
  ].join('\n'), reportV1.id)

  const now = Date.now()
  const shares = { [alice.id]: 75, [bob.id]: 25 }
  const interview = await alice.post(url + '/items', {
    title: '需求访谈（演示）', ownerId: alice.id, points: 10,
    criteria: '访谈至少四位同学并提交需求归纳', shares, dueAt: now + 1 * day
  })
  const interviewSubmission = await alice.post('/items/' + interview.id + '/submissions', {
    text: '需求访谈记录：四位同学均提到任务归属不清、贡献难核对；补充需求是每条结论要能回到原始证据。'
  })
  await bob.post('/submissions/' + interviewSubmission.id + '/confirm', { accepted: 100 })

  const overdue = await alice.post(url + '/items', {
    title: '数据整理（演示·已延期）', ownerId: bob.id, points: 10,
    criteria: '整理原始数据并提交摘要', shares, dueAt: now - 2 * day
  })
  const downstream = await alice.post(url + '/items', {
    title: '分析报告（演示·受前置阻塞）', ownerId: bob.id, points: 10,
    criteria: '根据数据提交分析结论', shares, dueAt: now + 5 * day,
    dependencies: [overdue.id]
  })
  const showcase = await alice.post(url + '/items', {
    title: '展示材料（演示）', ownerId: bob.id, points: 10,
    criteria: '提交展示文案', shares, dueAt: now + 4 * day
  })
  const showcaseSubmission = await bob.post('/items/' + showcase.id + '/submissions', {
    text: '展示材料第一版：包含背景、测试结果和总结，并说明贡献核对方式。'
  })
  await alice.post('/submissions/' + showcaseSubmission.id + '/confirm', { accepted: 100 })

  console.log(JSON.stringify({
    login: { account: 'alicedemo', password, name: 'Alice（演示组长）' },
    teammate: { account: 'bobdemo', password, name: 'Bob（演示组员）' },
    base, courseId: course.id, projectId: project.id, projectName: project.name,
    assignmentId: assignment.id, reportV1Id: reportV1.id, reportV2Id: reportV2.id,
    items: { interview: interview.id, overdue: overdue.id, downstream: downstream.id, showcase: showcase.id }
  }, null, 2))
}

await main()
