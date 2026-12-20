import {mkdir,writeFile,readFile,readdir} from 'node:fs/promises';
import {dirname,resolve} from 'node:path';
import {fileURLToPath} from 'node:url';
const dir=dirname(fileURLToPath(import.meta.url));
// Native SVG text, rectangles and paths; no raster text or external resources.
const N=(title, detail='', children=[], kind='part', source='')=>({title,detail,children,kind,source});
const P=(title,source,detail='',children=[])=>N(title,detail,children,'page',source);
const M=(title,detail='',children=[])=>N(title,detail,children,'modal');
const R=(title,detail='')=>N(title,detail,[],'ref');
const maps=[
 {file:'00-app-navigation.svg',title:'GroupPilot · 全部 UI 层级总图',sub:'Android 与 REST 服务 · 账号层 / 项目层 / 任务协作层',
 root:'MainActivity · 应用导航容器',rootDetail:'线条表示层级与包含关系；标有 → 的节点表示跳转或复用页面，详图中展开其内部交互。',
 trees:[
 N('01 入口与账号层','登录后进入项目库；账号层不显示项目底部标签',[
 P('登录与注册','LoginFragment','检查服务 · 注册新账号 · 恢复会话'),
 P('项目库','LibraryFragment','按课程列出项目 · 邀请与入组申请 · 任务卡片',[
 P('个人信息','ProfileFragment','头像与资料 · 技能与可用时间 · 提醒频率 · 密码与退出'),
 P('创建项目','CreateProjectFragment','选课程 / 新课程、名称、模板、总分、审批'),
 P('加入项目','JoinProjectFragment','邀请码 → 预览 → 加入；邀请条可预填'),
 P('个人全任务总览','TaskOverviewFragment','列表 / 周课表 / 月历 / 森林；个人工作量浮窗'),
 R('→ 板 · 项目主页','点击深蓝项目标题卡片'),
 R('→ 任务详情','点击项目内的小任务卡片'),
 ]),
 M('应用设置','大 / 中 / 小字号；从有齿轮入口的页面打开'),
 ]),
 N('02 项目协作层','进入项目后显示：板 / 收件箱 / 结算 / 材料',[
 P('板 · 项目主页','BoardFragment','阶段筛选、成员概览、待确认、任务列表',[
 R('→ 任务详情 / 新建任务','点击任务 / 点击 + 新建'),
 R('→ 个人全任务总览','查看跨项目任务和工作量'),
 P('延期预测与风险预警','RiskFragment','规则预测 · AI 解释 · 动态调整草稿与提交'),
 P('项目设置','ProjectSettingsFragment','项目名称、审批、归档、切换与退出'),
 P('操作记录','AuditFragment','从项目设置或工作项详情打开项目审计记录'),
 ]),
 P('收件箱','InboxFragment','待验收、未决提案、通知与已读',[
 P('计划与审批','PlanFragment','计划版本 · 变更差异 · 相关成员确认'),
 ]),
 P('结算单','ReportFragment','项目总分、成员贡献占比、争议和 AI 贡献分析入口',[
 P('AI 贡献分析与报告','ContributionFragment','成员占比公式 · AI 贡献解读 · 报告快照生成与列表'),
 P('报告快照详情','ReportDetailFragment','不可变快照 · 完整性校验 · JSON 导出'),
 P('成员明细','ScoreDetailFragment','已计入和未计分工作项 → 逐项算式与详情'),
 ]),
 P('材料','MaterialsFragment','上传、版本和解析状态',[
 P('AI 解读与分工','AiFragment','从材料与证据进入，核对双语要求、编辑分工并发起提案'),
 P('AI 成果检查','AssessmentFragment','从材料或任务细则进入，核对验收依据与缺失项，确认个人进度'),
 P('原文定位','RequirementFragment','从材料证据进入，查看原文并对照工作项'),
 ]),
 P('小组总览','GroupOverviewFragment','各项目标签页右上角组名 → 成员 / 邀请 / 权限'),
 ]),
 N('03 任务处理层','由项目库、板、收件箱或全任务总览打开',[
 P('任务详情','ItemDetailFragment','细则、三层完成比例、分摊、证据、贡献、改动记录',[
 P('新建或编辑工作项','ItemEditFragment','分摊、前置依赖、截止、标准 · 提议调整或拆分'),
 P('任务细则与进度','ProgressFragment','量化个人目标 · 更新完成数量 · 进展说明'),
 P('提交成果','SubmitFragment','选择文件、链接或文字并提交验收'),
 P('成果与验收记录','SubmissionHistoryFragment','历次提交、验收结果与理由'),
 P('完成确认','ConfirmFragment','0% / 50% / 100% · 预览计分影响'),
 P('材料与证据','EvidenceFragment','版本、下载、重新解析、人工证据与定位',[
 P('版本成果对比','CompareFragment','同一材料多版本的新增、已解决、仍缺失与引文定位'),
 ]),
 P('修正与异议','CorrectionFragment','修正、异议、线下贡献与关联材料'),
 R('→ 结算单','已完成任务主按钮；复用 ReportFragment'),
 ]),
 M('修改密码','个人信息入口；旧密码、新密码、确认密码'),
 M('成员管理弹窗','小组总览入口；邀请 / 权限 / 请离确认'),
 ]),
 ],notes:['项目内四个标签彼此切换，子页通过返回栈回到上一级。','任务详情与任务总览可以从多个入口打开。','数据来自服务端。进入页面、主动刷新和写入后按需同步。']},
 {file:'01-profile-and-task-overview.svg',title:'个人信息与任务总览 · 视图森林',sub:'两个账号级页面 · 四种任务视图 · 固定底部个人工作量面板',root:'项目库 · 头像 / 树状图按钮；板 · 树状图按钮',rootDetail:'个人信息从头像进入；个人全任务总览从项目库或板进入。',trees:[
 P('个人信息','ProfileFragment','默认只读；编辑按钮才开启表单',[
 N('只读资料','头像、实名、账号、电话、邮箱'),
 N('编辑个人信息','点击进入可修改状态',[
 N('选择头像','系统相册选择；先作为草稿'),
 N('保存资料','登录账号固定，其他个人资料提交到服务端'),
 N('取消编辑','恢复保存前字段与头像'),
 ]),
 N('协作资料','技能与空闲时间在小组中可见。'),
 N('提醒周期','设为 0 关闭周期提醒，验收和邀请等事件保留。'),
 M('修改密码','验证旧密码，更新当前会话。'),
 N('退出登录','清除本地会话并向服务端请求注销。'),
 ]),
 P('个人全任务总览','TaskOverviewFragment','默认我的任务；跨项目查看',[
 N('共享筛选栏','我的任务 / 全部成员；全部项目 / 单个项目'),
 N('列表视图','按 DDL、项目、状态、工作量、名称排序',[
 R('→ 任务详情','任务卡展示小任务与本人完成比例'),
 ]),
 N('周课表视图','周一至周日；横向查看整周；前周 / 今天 / 后周',[
 R('→ 任务详情','每一天列出当天截止的任务'),
 ]),
 N('月历视图','前月 / 今天 / 后月；日期格显示任务数',[
 N('日期筛选','点日期列出当天任务；再点恢复整月'),
 R('→ 任务详情','通过日历下面的任务卡片打开'),
 ]),
 N('森林视图','月份 → 大项目 → 小任务 + DDL',[
 N('折叠 / 展开','月份和项目节点均可独立折叠'),
 R('→ 任务详情','点击树上的小任务卡片'),
 ]),
 N('未设置有效截止日期','周 / 月视图下单列，避免任务遗漏'),
 ]),
 N('底部吸附 · 我的工作量','总览内固定面板；不遮盖中间滚动区域',[
 N('收起 / 展开','收起显示本人任务数、完成比例'),
 N('完成情况图','细则实现与期望比例；四种状态的工作量',[
 N('状态分布','待开始 / 进行中 / 待确认 / 已完成'),
 ]),
 N('项目分布图','按大项目展示个人承担工作量占比'),
 N('截止分布图','按日期汇总本人尚未完成的工作量'),
 N('筛选联动','跟随项目和周 / 月范围；切全部成员仍显示本人'),
 N('进度过渡动画','首次 0 → 目标；切换从当前值 → 新值',[
 N('快速连续切换','沿实际已显示进度接续；页面切换淡入'),
 ]),
 N('统计口径','任务分值 × 本人分摊；细则实现 ≠ 已验收贡献'),
 ]),
 ],notes:['总览按当前账号读取未归档项目。','量化细则记录实际进度，验收后才计算贡献。','四种视图共用一个 TaskOverviewFragment。']},
 {file:'02-group-overview-and-permissions.svg',title:'项目主页、小组管理与项目设置',sub:'角色、成员、邀请、审批与项目记录',root:'项目库 → 项目名称 → 板',rootDetail:'点小组名管理成员。点项目设置进入计划与审批、操作记录及归档等功能。',trees:[
 P('板 · 项目主页','BoardFragment','项目底部四标签中的“板”',[
 N('项目抬头','回项目库、课程、组名、项目名、计划版本'),
 N('阶段计数 / 筛选','待开始 / 进行中 / 待确认 / 已完成'),
 N('成员概览','姓名与当前贡献占比'),
 N('待你确认','点开第一条待确认的任务详情'),
 N('项目任务列表','按阶段分组；圆角卡片之间留白',[
 N('收起 / 展开项目任务','折叠整个项目的任务列表'),
 R('→ 任务详情','点击任意工作项'),
 R('→ 新建 / 编辑工作项','+ 新建入口；已有项编辑从详情进入'),
 ]),
 R('→ 个人全任务总览','个人跨项目视图与工作量图表'),
 R('→ 项目设置','项目标题下面的设置入口'),
 R('→ 小组总览','右上角组名；其他项目标签页亦有此入口'),
 ]),
 P('小组总览','GroupOverviewFragment','组名、项目、人数、细则实现比例与成员卡片',[
 N('成员卡片','姓名、账号、角色、技能与可用时间'),
 M('邀请成员','组长或管理员可操作',[
 N('定向邀请','使用已注册账号，对方在项目库查看或拒绝。'),
 N('通用邀请码','生成和复制邀请码，可撤回未失效的邀请。'),
 N('加入申请','开启审批后需批准或拒绝。'),
 ]),
 M('权限管理','仅组长可调整其他人的管理员 / 成员身份'),
 M('请离确认','组长可请离其他成员；管理员仅能请离普通成员',[
 N('未完成任务拦截','先转交负责人及分摊，再请离'),
 N('组长 / 本人保护','不能在此请离自己或组长'),
 N('历史记录保留','被请离者转存历史成员，保留成果归属'),
 ]),
 N('普通成员视角','查看成员与进度；无管理按钮'),
 N('加载失败','提示错误并允许重试'),
 ]),
 P('项目设置','ProjectSettingsFragment','管理项目与切换项目',[
 R('→ 小组总览','成员、发邀请、处理申请'),
 M('修改项目与小组名称','组长或管理员可操作。'),
 N('加入审批开关','管理者选择直接入组或先审批。'),
 P('计划与审批','PlanFragment','版本记录、提案差异与投票'),
 P('操作记录','AuditFragment','按序号读取服务端审计记录'),
 M('归档和恢复','限组长。归档后只读。'),
 R('→ 切换项目','回到项目库'),
 M('退出项目','组长不可退出，其他成员需先交接工作。'),
 ]),
 ],notes:['管理员只可移除普通成员。','申请通过前没有项目访问权。','历史结算保留已离组成员的贡献。']},
 {file:'03-task-material-and-analysis.svg',title:'任务细则、成果提交、验收与结算',sub:'手动分工与量化进度 · 多种文件格式 · 贡献核对',root:'工作项详情 · 协作与验收入口',rootDetail:'从项目库、看板、收件箱、任务总览或结算进入。材料和结算也可从项目底部标签打开。',trees:[
 P('任务详情','ItemDetailFragment','编号、标题、状态、负责人、分值、分摊',[
 N('三层完成比例','整个大项目 / 整个小任务 / 我的负责部分'),
 P('任务细则与进度','ProgressFragment','目标数量、实际数量、单位、责任人',[
 N('个人细则','新增量化目标，更新本人细则的完成数量。'),
 N('工作进展','记录进度说明，查看历史进展。'),
 ]),
 N('验收依据','验收标准、成果证据、分摊、贡献算式、操作记录'),
 P('新建或编辑工作项','ItemEditFragment','名称、负责人、分值、分摊、依赖、截止与说明',[
 M('调整分工','已有分工的变更、删除和拆分需走提案。'),
 ]),
 P('修正与异议','CorrectionFragment','调整验收比例、标准或实际分摊，可关联材料。'),
 R('→ 提交成果或完成确认','主操作随状态和成员身份变化。'),
 ]),
 P('提交成果','SubmitFragment','文件、链接或文字，可附备注',[
 N('选择文件','通过系统选择器上传文件，单份不超过 20 MB。'),
 N('链接或文字','提供可访问的链接或直接填写内容。'),
 R('→ 返回任务详情','提交后等待其他成员验收。'),
 P('成果与验收记录','SubmissionHistoryFragment','历次提交、文件、链接、验收人和原因'),
 P('材料与证据','EvidenceFragment','在材料页或成果记录中打开',[
 N('解析与版本','进度、失败重试、上传新版本、历史版本和下载'),
 M('手动补证','填写页码、幻灯片、段落或音频时间段及原文。'),
 P('版本成果对比','CompareFragment','存在多个版本时对照前后版，引文回到对应版本',[
 R('→ 原文定位','核对新增、已解决与仍缺失项的引文'),
 ]),
 P('AI 解读与分工','AiFragment','确认后发送至 DeepSeek，生成结果保存在服务端',[
 M('语音转写','确认发送音频，按照片段核对文字及起止时间'),
 R('→ 原文定位','核对中英文要求、原文和置信度'),
 M('编辑智能分工','基础分用完后选择未提交任务，调整负责人和分摊'),
 R('→ 计划与审批','受影响成员同意后才新增或调整工作项')
 ]),
 P('AI 成果检查','AssessmentFragment','按工作项验收标准检查已解析材料或转写文本',[
 R('→ 原文定位','核对证据、缺失项和后续任务'),
 M('确认个人进度','复核自评比例或调整个人细则数量，不改变验收与积分')
 ]),
 P('原文定位','RequirementFragment','预览 PDF 页或截图，查看原文与前后证据。'),
 R('→ 工作项详情','对照验收标准。')
 ]),
 ]),
 N('项目材料与结算','底部标签入口及验收流程',[
 P('材料','MaterialsFragment','查看各材料最新版本与解析状态',[
 R('→ 材料与证据','查看原文、版本、重试与人工补证。'),
 N('上传材料','选择文件，上传后轮询处理进度。'),
 ]),
 P('完成确认','ConfirmFragment','任务详情 → 非提交人确认',[
 N('选择验收比例','0% / 50% / 100%；预览积分及待确认数变化'),
 N('确认后生效','更新任务状态、完成度、确认人和确认时间'),
 ]),
 P('延期预测与风险预警','RiskFragment','从板进入，查看规则预测、AI 解释与动态调整草稿',[
 R('→ 计划与审批','提交调整草稿后由受影响成员确认'),
 ]),
 P('结算单','ReportFragment','分值、成员占比、未决项目与 AI 贡献分析入口',[
 P('AI 贡献分析与报告','ContributionFragment','贡献公式、AI 解读、报告快照生成与列表'),
 P('报告快照详情','ReportDetailFragment','完整性指纹、核算明细、冻结解读与 JSON 导出'),
 P('成员明细','ScoreDetailFragment','逐项核对实际分摊和计算结果。'),
 ]),
 P('计划与审批','PlanFragment','历史版本、变更差异、依据及投票回执'),
 ]),
 ],notes:['个人积分为各项基础分乘以已验收比例和实际分摊比例后求和。','待验收与争议项暂不计分。总分为零时不计算占比。','文件解析和 AI 建议不会自动计分或改动计划；调整提案需受影响成员确认。']},
];
const esc=s=>String(s).replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;');
const widthOf=(s,size)=>[...s].reduce((v,c)=>v+size*(c.codePointAt(0)>255?1:0.57),0);
function wrap(s,width,size){const lines=[];let line='';for(const c of s){if(c==='\n'||widthOf(line+c,size)>width){lines.push(line);line=c==='\n'?'':c;}else line+=c;}if(line)lines.push(line);return lines;}
const W=2040,margin=60,laneW=620,laneGap=30,indent=25,gap=12;
const kindStyle={page:['#315d93','#ffffff','页面'],part:['#607283','#f5f7fa','区域'],modal:['#b4472e','#fff3ed','弹窗'],ref:['#177e80','#eef8f5','跳转']};
function render(map){
 const boxes=[],edges=[],lanes=[];const titles=new Set();
 function place(node,lane,depth,y,parent){
  const x=margin+lane*(laneW+laneGap)+16+depth*indent,w=laneW-32-depth*indent;
  const title=wrap(node.title,w-83,20),details=wrap(node.detail,w-32,15),sources=node.source?wrap(node.source,w-32,12):[];
  const h=18+title.length*27+(details.length?8+details.length*23:0)+(sources.length?8+sources.length*18:0)+16;
  const box={...node,x,y,w,h,title,details,sources};boxes.push(box);if(node.source)titles.add(node.source);
  if(parent)edges.push({x1:parent.x+11,y1:parent.y+parent.h,x2:x,y2:y+22});
  let next=y+h+gap;for(const child of node.children)next=place(child,lane,depth+1,next,box);return next;
 }
 const ends=map.trees.map((tree,i)=>{const end=place(tree,i,0,300,null);lanes.push({x:margin+i*(laneW+laneGap),end});return end;});
 const floor=Math.max(...ends)+25,H=floor+210;
 const texts=(lines,x,y,size,color,weight=400,step=23)=>lines.map((t,i)=>`<text x="${x}" y="${y+i*step}" font-size="${size}" fill="${color}" font-weight="${weight}">${esc(t)}</text>`).join('');
 const cards=boxes.map(b=>{const [stroke,fill,badge]=kindStyle[b.kind];const dark=b.source&&b.title[0].includes('项目库');return `<g id="${esc(b.source||'node-'+boxes.indexOf(b))}" aria-label="${esc(b.title.join('')+'：'+b.detail)}"><title>${esc(b.source||b.detail)}</title><rect x="${b.x}" y="${b.y}" width="${b.w}" height="${b.h}" rx="12" fill="${dark?'#315d93':fill}" stroke="${stroke}" stroke-width="1.4" ${b.kind==='ref'?'stroke-dasharray="5 4"':''}/><rect x="${b.x+12}" y="${b.y+15}" width="3" height="23" rx="1.5" fill="${dark?'#ffffff':stroke}"/>${texts(b.title,b.x+24,b.y+34,20,dark?'#fff':'#10283e',600,27)}<text x="${b.x+b.w-14}" y="${b.y+32}" text-anchor="end" font-size="11" fill="${dark?'#fff':stroke}">${badge}</text>${texts(b.details,b.x+16,b.y+18+b.title.length*27+20,15,dark?'#e0e8f2':'#526578',400,23)}${texts(b.sources,b.x+16,b.y+b.h-16,12,dark?'#e0e8f2':'#748494',400,18)}</g>`;}).join('\n');
 const connectors=edges.map(e=>`<path d="M${e.x1},${e.y1} V${e.y2} H${e.x2}"/>`).join('');
 const footer=map.notes.map((t,i)=>texts(wrap('• '+t,W-2*margin,16),margin,floor+58+i*32,16,'#526578')).join('');
 const links=maps.map((m,i)=>`<a href="${m.file}"><text x="${margin+i*465}" y="${H-28}" fill="#315d93" font-size="15">${i===0?'00 总图':i===1?'01 个人信息与任务总览':i===2?'02 小组与项目管理':'03 任务、材料与结算'} ↗</text></a>`).join('');
 const svg=`<?xml version="1.0" encoding="UTF-8"?>
<svg xmlns="http://www.w3.org/2000/svg" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}" role="img" aria-labelledby="map-title map-desc"><title id="map-title">${esc(map.title)}</title><desc id="map-desc">${esc(map.sub)}</desc><style>text{font-family:'Microsoft YaHei','Noto Sans CJK SC',sans-serif}a:hover text{text-decoration:underline}</style><rect width="100%" height="100%" fill="#f1f3f5"/>
${texts([map.title],margin,70,34,'#10283e',700)}${texts([map.sub],margin,110,17,'#526578')}
<text x="${margin}" y="147" font-size="14" fill="#607283">图例：蓝边 = 独立页面　灰边 = 页内区域 / 模式　赭边 = 弹窗　绿虚框 = 跳转或复用页　树线 = 层级包含关系</text>
<rect x="${margin}" y="176" width="${W-margin*2}" height="82" rx="15" fill="#315d93"/>
${texts([map.root],margin+24,209,22,'#fff',600)}${texts([map.rootDetail],margin+24,237,15,'#e4eaf2')}
${lanes.map(l=>`<path d="M${l.x+laneW/2},258 V300" stroke="#a8b8c8" stroke-width="2"/><rect x="${l.x}" y="284" width="${laneW}" height="${l.end-284+4}" rx="18" fill="#e4eaf2"/>`).join('')}
<g fill="none" stroke="#a8b8c8" stroke-width="1.6">${connectors}</g>${cards}
<path d="M${margin},${floor} H${W-margin}" stroke="#c9d4df"/>
${texts(['当前实现说明'],margin,floor+26,17,'#10283e',600)}${footer}${links}</svg>`;
 return {svg,H,pages:[...titles],boxes};
}
await mkdir(dir,{recursive:true});
const manifests=[];
for(const map of maps){const out=render(map);await writeFile(resolve(dir,map.file),out.svg);manifests.push({file:map.file,width:W,height:out.H,pages:out.pages,nodes:out.boxes.length});}
const screenDir=resolve(dir,'../../app/src/main/java/com/example/mycoursepractice/screens');
const screenFiles=[];
for (const file of (await readdir(screenDir)).filter(f=>f.endsWith('.kt')).sort()) {
 const source=await readFile(resolve(screenDir,file),'utf8');
 for (const match of source.matchAll(/^class (\w+Fragment)\s*:/gm)) screenFiles.push(match[1]);
}
const included=new Set(manifests[0].pages);const missing=screenFiles.filter(f=>!included.has(f));
if(missing.length)throw Error('Missing pages in overall map: '+missing.join(','));
await writeFile(resolve(dir,'manifest.json'),JSON.stringify({source:'app/src/main/java/com/example/mycoursepractice',screenCount:screenFiles.length,missing,diagrams:manifests},null,2));
await writeFile(resolve(dir,'README.md'),`# GroupPilot 当前 UI 层级图

[浏览总页](index.html) · [页面与权限](../UI功能与层级.md) · [服务端接口](../../server/README.md)

总图覆盖 ${screenFiles.length} 个 Fragment，包括与其他页面共用 Kotlin 文件的类。

- [00 页面导航总图](00-app-navigation.svg)
- [01 个人信息与任务总览](01-profile-and-task-overview.svg)
- [02 小组与项目管理](02-group-overview-and-permissions.svg)
- [03 任务、材料与结算](03-task-material-and-analysis.svg)

SVG 可在浏览器中查看，底部链接可跳转。树线表示包含关系，虚线框表示复用入口。同目录的旧版 PNG 作为历史资料与 OCR 测试样本保留。

在仓库根目录运行 \`node docs/ui-map/generate.mjs\` 重新生成图、浏览页和清单。生成器检查总图是否覆盖 screens 目录中的各 Fragment 类。图尺寸和覆盖信息见 [manifest.json](manifest.json)。
`);
await writeFile(resolve(dir,'index.html'),`<!doctype html><html lang="zh-CN"><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>GroupPilot UI 层级图</title><style>body{margin:0;background:#f1f3f5;font:16px 'Microsoft YaHei',sans-serif;color:#10283e}header{padding:24px;position:sticky;top:0;background:white}nav{display:flex;gap:20px;flex-wrap:wrap}a{color:#315d93}section{padding:24px}img{width:100%;height:auto;border-radius:16px}h2{font-size:20px}</style><header><nav>${maps.map((m,i)=>`<a href="#map${i}">${m.title}</a>`).join('')}</nav></header>${maps.map((m,i)=>`<section id="map${i}"><h2><a href="${m.file}" target="_blank">${m.title} ↗ 原尺寸 SVG</a></h2><img src="${m.file}" alt="${m.title}"></section>`).join('')}</html>`);
console.log(JSON.stringify(manifests));
