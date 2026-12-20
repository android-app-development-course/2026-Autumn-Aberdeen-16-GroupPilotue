// Real-provider smoke check. Only run after confirming the current API cost and data scope.
// Usage: node scripts/live-ai-check.js --yes
import assert from 'node:assert/strict'
import { setTimeout as delay } from 'node:timers/promises'
import { fixture } from '../test/support.js'
import { fromConfig } from '../src/ai/deepseek.js'

if (!process.argv.includes('--yes')) {
  console.error('该脚本会发起真实付费 API 请求。确认后运行：node scripts/live-ai-check.js --yes')
  process.exit(1)
}

const ai = fromConfig()
if (!ai) {
  console.error('server/.env 或环境中未配置 DeepSeek 密钥')
  process.exit(1)
}

const hour = 60 * 60 * 1000
const day = 24 * hour
const log = (label, value = '') => {
  const text = typeof value === 'string' ? value : JSON.stringify(value)
  console.log(text ? `${label} · ${text}` : label)
}

async function settle(client, path, readJob, jobId, label, limitMs = 150000) {
  const startedAt = Date.now()
  while (Date.now() - startedAt < limitMs) {
    const state = await client.get(path)
    const job = readJob(state)
    if (job && job.id === jobId && ['completed', 'failed'].includes(job.status)) {
      if (job.status === 'failed') throw new Error(`${label}失败：${job.error ?? '未知错误'}`)
      log(label, `completed · ${(Math.round((Date.now() - startedAt) / 100) / 10).toFixed(1)}s`)
      return state
    }
    await delay(400)
  }
  throw new Error(`${label}超时：${limitMs}ms`)
}

function checkCitation(anchors, citation) {
  const anchor = anchors.find(row => row.id === citation.anchorId)
  assert.ok(anchor, '引文定位失败：anchor 不存在')
  assert.ok(anchor.text.includes(citation.quote), '引文定位失败：原文不包含引文')
}

async function main() {
  const cleanups = []
  const f = await fixture({ after: fn => cleanups.push(fn) }, ai)
  try {
    log('使用模型', ai.model)
    const { a, b, p, url } = await f.group()
    await a.patch('/me', { displayName: 'Alice（虚构）', skills: '数据整理、测试、项目管理', availability: '每周 8 小时' })
    await b.patch('/me', { displayName: 'Bob（虚构）', skills: '分析、写作、展示', availability: '每周 10 小时' })
    log('临时项目', p.id)

    // 1. 作业要求解读
    const assignment = await a.upload(p.id, 'fictional-assignment.txt', [
      '课程作业要求：',
      '1. 提交一个可运行的原型和一份项目报告。',
      '2. 报告不超过 10 页，必须包含需求分析、测试结果和总结。',
      '3. 截止日期为 2026-12-31。',
      ''
    ].join('\n'))
    assert.equal((await a.job(assignment.jobId)).status, 'completed')
    const aiPath = '/materials/' + assignment.id + '/ai'
    const before = await a.get(aiPath)
    assert.equal(before.configured, true)
    const reqStart = await a.post(aiPath, { kind: 'requirements', consent: true, stamp: before.stamp })
    const reqState = await settle(a, aiPath, s => s.job, reqStart.id, '1/5 作业解读')
    const requirements = reqState.analysis.result.requirements
    assert.ok(Array.isArray(requirements) && requirements.length > 0, '模型没有提取到任何要求')
    const reqAnchors = (await a.get('/materials/' + assignment.id + '/evidence')).anchors
    requirements.forEach(row => checkCitation(reqAnchors, row))
    log('1/5 作业解读结果', `${requirements.length} 条要求 · 首条：${requirements[0].zh.slice(0, 60)}`)

    // 2. 版本成果对比
    const v1Text = '第一版成果报告：包含项目背景、需求分析和初步方案，缺少测试结果与总结。\n'
    const v2Text = '第二版成果报告：包含项目背景、需求分析、初步方案、测试结果与总结。\n'
    const v1 = await a.upload(p.id, 'fictional-report.txt', v1Text)
    assert.equal((await a.job(v1.jobId)).status, 'completed')
    const v2 = await a.upload(p.id, 'fictional-report.txt', v2Text, v1.id)
    assert.equal((await a.job(v2.jobId)).status, 'completed')
    const comparePath = '/materials/' + v2.id + '/compare'
    const compareBefore = await a.get(comparePath)
    assert.equal(compareBefore.canCompare, true)
    assert.equal(compareBefore.previous.id, v1.id)
    const cmpStart = await a.post(comparePath, { previousId: v1.id, consent: true, stamp: compareBefore.stamp })
    const cmpState = await settle(a, comparePath, s => s.job, cmpStart.id, '2/5 版本对比')
    const cmp = cmpState.result.result
    assert.ok(Array.isArray(cmp.changes))
    const beforeAnchors = (await a.get('/materials/' + v1.id + '/evidence')).anchors
    const afterAnchors = (await a.get('/materials/' + v2.id + '/evidence')).anchors
    for (const change of cmp.changes) {
      if (change.before) {
        assert.equal(change.before.fileId, v1.id)
        checkCitation(beforeAnchors, change.before)
      }
      if (change.after) {
        assert.equal(change.after.fileId, v2.id)
        checkCitation(afterAnchors, change.after)
      }
    }
    log('2/5 版本对比结果', `${JSON.stringify(cmp.counts)} · ${cmp.changes.length} 条变化 · ${cmp.summary.slice(0, 80)}`)

    // 3. 规则延期预测与 AI 风险解释
    const now = Date.now()
    const overdue = await a.post(url + '/items', {
      title: '数据整理（虚构）', ownerId: b.id, points: 10, criteria: '整理原始数据并提交摘要',
      shares: { [a.id]: 75, [b.id]: 25 }, dueAt: now - 2 * day
    })
    const downstream = await a.post(url + '/items', {
      title: '分析报告（虚构）', ownerId: b.id, points: 10, criteria: '根据数据提交分析结论',
      shares: { [a.id]: 75, [b.id]: 25 }, dueAt: now + 5 * day, dependencies: [overdue.id]
    })
    const independent = await a.post(url + '/items', {
      title: '展示材料（虚构）', ownerId: b.id, points: 10, criteria: '提交展示文案',
      shares: { [a.id]: 75, [b.id]: 25 }, dueAt: now + 4 * day
    })
    const risks = await a.get(url + '/risks')
    assert.equal(risks.risks.length, 2, '应仅有延期任务与其下游任务进入风险列表')
    assert.ok(risks.risks.some(row => row.itemId === overdue.id && row.severity === 'high'))
    assert.ok(risks.risks.some(row => row.itemId === downstream.id && row.paths.some(path => path.includes(overdue.id))))
    assert.ok(!risks.risks.some(row => row.itemId === independent.id))
    log('3/5 规则延期预测', `${risks.risks.map(row => `${row.severity}:${row.title}`).join(' / ')}`)
    const riskStart = await a.post('/projects/' + p.id + '/risks/explain', { consent: true, stamp: risks.stamp })
    const riskState = await settle(a, url + '/risks', s => s.explanationJob, riskStart.id, '3/5 AI 风险解释')
    assert.equal(riskState.explanation.result.items.length, 2)
    log('3/5 风险解释结果', riskState.explanation.result.overall.slice(0, 100))

    // 4. AI 动态分工草稿 -> 正式提案 -> 双方确认
    const adjustStart = await a.post('/projects/' + p.id + '/adjustment-drafts', { consent: true, stamp: riskState.stamp })
    const adjusted = await settle(a, url + '/risks', s => s.adjustmentJob, adjustStart.id, '4/5 动态分工草稿')
    const adjustment = adjusted.adjustment
    const draft = adjustment.result
    assert.ok(draft.tasks.length >= 1 && draft.changes.length >= 1)
    log('4/5 分工草稿结果', `${draft.changes.length} 项调整 · ${draft.overall.slice(0, 90)}`)
    const proposal = await a.post('/adjustment-drafts/' + adjustment.id + '/propose', {
      reason: '真实 API 冒烟测试：采纳动态分工草稿', changes: draft.changes
    })
    assert.equal(proposal.kind, 'plan')
    let proposalView = await a.get('/proposals/' + proposal.id)
    const clients = new Map([[a.id, a], [b.id, b]])
    for (const vote of proposalView.votes) {
      assert.ok(clients.has(vote.userId), '提案投票人超出虚构小组范围')
      if (!vote.decision) await clients.get(vote.userId).post('/plan-proposals/' + proposal.id + '/confirm', { approve: true })
    }
    proposalView = await a.get('/proposals/' + proposal.id)
    assert.equal(proposalView.status, 'approved')
    log('4/5 分工审批', `approved · 投票 ${proposalView.votes.length} 人`)

    // 5. 确认一项成果，生成 AI 贡献解读与不可变报告快照
    const items = await a.get(url + '/items')
    const showcase = items.find(row => row.id === independent.id)
    assert.ok(showcase)
    const submitter = showcase.ownerId === a.id ? a : b
    const reviewer = submitter === a ? b : a
    const submission = await submitter.post('/items/' + showcase.id + '/submissions', {
      text: '展示材料第一版：包含背景、测试结果和总结。'
    })
    await reviewer.post('/submissions/' + submission.id + '/confirm', { accepted: 100 })
    const contributionPath = '/projects/' + p.id + '/contribution'
    const pending = await a.get(contributionPath)
    assert.equal(pending.report.verification.ok, true)
    assert.ok(pending.report.total > 0)
    const explainStart = await a.post(contributionPath + '/explain', { consent: true, stamp: pending.stamp })
    const explained = await settle(a, contributionPath, s => s.explanationJob, explainStart.id, '5/5 AI 贡献解读')
    assert.equal(explained.explanation.result.members.length, 2)
    assert.deepEqual([...new Set(explained.explanation.result.members.map(member => member.memberId))].sort(), [a.id, b.id].sort())
    log('5/5 贡献解读结果', `${explained.report.total} 分 · ${explained.explanation.result.summary.slice(0, 100)}`)
    const report = await a.post('/projects/' + p.id + '/reports', { includeExplanation: true })
    assert.ok(report.data.aiExplanation)
    const stored = await a.get('/reports/' + report.id)
    assert.equal(stored.integrity, true)
    log('5/5 报告快照', `总数 ${stored.data.total} 分 · 指纹 ${stored.digest.slice(0, 16)}… · integrity=${stored.integrity}`)

    log('真实 API 冒烟检查完成', '5 次真实模型调用均通过服务端校验')
  } finally {
    for (const fn of cleanups.reverse()) await fn()
  }
}

await main()
