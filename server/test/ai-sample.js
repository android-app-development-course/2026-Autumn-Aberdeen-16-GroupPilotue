// Only injected into disposable integration fixtures. No provider key or outbound calls.
export const simulated = {
  model:'test-only',
  async transcribe() { return '已完成两个界面。The third screen is still in progress.' },
  async generate({input}) {
    if (input.previous && input.current) {
      const previous = input.previous.sources[0], current = input.current.sources[0]
      return { summary:'当前版本新增了内容并解决了部分缺项', changes:[
        { status:'added', title:'新增内容', detail:'当前版本新增了成果',
          after:{ source:1, quote:current.text.slice(0,Math.min(20,current.text.length)) }, confidence:'high' },
        { status:'resolved', title:'已解决项', detail:'上一版的缺项在当前版已补充',
          before:{ source:1, quote:previous.text.slice(0,Math.min(20,previous.text.length)) },
          after:{ source:1, quote:current.text.slice(0,Math.min(20,current.text.length)) }, confidence:'medium' },
        { status:'still_missing', title:'仍缺项', detail:'两版均未看到补充说明', confidence:'low' }
      ] }
    }
    if (input.members && input.tasks) return {
      summary:'贡献分析基于当前已确认记录',
      members:input.members.map(member=>({ member:member.member, summary:'已核对当前贡献',
        evidence:'当前积分 '+member.score+'，来自已确认任务', next:'补充对应交付证据', confidence:'medium' })),
      tasks:input.tasks.map(task=>({ task:task.task, comment:'已核对任务状态为 '+task.status })),
      caveats:['待验收或争议确认后占比可能变化']
    }
    if (input.risks && input.ready) return {
      overall:'先处理关键路径风险',
      items:input.risks.map(risk=>({ task:risk.task, explanation:'规则预测存在延期风险',
        suggestion:'尽快确认进度并调整分工', confidence:'medium' }))
    }
    if (input.risks && input.tasks) {
      const task = input.tasks[0], other = input.people.find(person => person.code !== task.owner) ?? input.people[0]
      return { overall:'把部分工作转给时间更充足的成员', tasks:[{
        task:task.task, owner:other.code, shares:{ [task.owner]:50,[other.code]:50 },
        due:task.due && task.due >= input.today ? task.due : null,
        reason:'降低负责人延期风险', confidence:'medium'
      }] }
    }
    if (input.criteria) {
      const ref={ source:1,quote:input.sources[0].text.slice(0,30) }
      return { title:input.title,percent:67,confidence:'high',next:'请补充第三个界面',
        findings:[{ criterion:input.criteria,status:'partial',detail:'已完成两个界面',...ref }],
        updates:input.checkpoints.length ? [{point:1,title:'完成界面',achieved:2,...ref}] : [] }
    }
    if (input.sources?.[0]?.text==='No assignment requirements') return { requirements:[],missing:['截止时间'] }
    if (input.sources) return {
      requirements:[{ source:1, quote:input.sources[0].text.slice(0,30),
        zh:'提交一份原型和一份报告',en:'Submit a prototype and a report',confidence:'high' }],
      missing:['截止时间']
    }
    if (input.tasks) return { tasks:input.tasks.map(t=>({
      task:t.task,owner:'M2',shares:{ M1:25,M2:75 },reason:'M2 负责撰写，M1 审校',
      confidence:'medium',requirement:1
    })) }
    return { tasks:[
      { title:'原型设计',description:'设计三页，预计 2 小时',criteria:'三页可操作',owner:'M1',
        points:20,shares:{ M1:100 },after:[],requirement:1,reason:'M1 擅长设计',confidence:'high',due:null },
      { title:'报告初稿',description:'编写初稿，预计 1 小时',criteria:'包含原型截图',owner:'M2',
        points:10,shares:{ M1:25,M2:75 },after:[1],requirement:1,reason:'M2 擅长写作',confidence:'medium',due:'2099-01-01' }
    ] }
  }
}
