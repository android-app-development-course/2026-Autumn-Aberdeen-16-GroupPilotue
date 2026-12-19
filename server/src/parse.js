import { copyFile, mkdir } from 'node:fs/promises'
import { crc32 } from 'node:zlib'
import { join, extname } from 'node:path'
import { fromBufferPromise } from 'yauzl'
import { SaxesParser } from 'saxes'
import { imageSize } from 'image-size'
import { check, dataDir } from './core.js'

const types = {
  pdf:'application/pdf', txt:'text/plain', png:'image/png', jpg:'image/jpeg', jpeg:'image/jpeg',
  docx:'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  pptx:'application/vnd.openxmlformats-officedocument.presentationml.presentation',
  m4a:'audio/mp4', mp3:'audio/mpeg', wav:'audio/wav', ogg:'audio/ogg', flac:'audio/flac'
}
export function format(name) {
  const ext = extname(name).toLowerCase().slice(1)
  check(Object.hasOwn(types,ext),'不支持该文件格式',415,'UNSUPPORTED_TYPE')
  return { ext,mime:types[ext] }
}
const decode = bytes => new TextDecoder('utf8',{ fatal:true }).decode(bytes)

async function office(bytes,ext,readText) {
  const zip = await fromBufferPromise(bytes)
  const xml = new Map()
  let size = 0, count = 0, main = false
  try {
    check(zip.entryCount <= 5000,'文档条目过多')
    for await (const entry of zip.eachEntry()) {
      const path = entry.fileName
      check(!entry.isEncrypted() && !/vbaProject\.bin$/i.test(path),'不支持加密或宏文件')
      if (path === (ext==='docx' ? 'word/document.xml':'ppt/presentation.xml')) main = true
      if (ext === 'docx' ? path !== 'word/document.xml' :
        !/^ppt\/(slides\/slide\d+\.xml|presentation\.xml|_rels\/presentation\.xml\.rels)$/.test(path)) continue
      size += entry.uncompressedSize
      check(size <= 32*1024**2 && ++count <= 502,'文档内容过大')
      if (!readText) continue
      const chunks = []
      for await (const chunk of await zip.openReadStreamPromise(entry)) chunks.push(chunk)
      const raw = Buffer.concat(chunks)
      check(crc32(raw) === entry.crc32,'文档内容校验失败')
      xml.set(path,decode(raw))
    }
  } finally { zip.close() }
  check(main && count,'文档目录不完整')
  return xml
}

export async function inspect(name,bytes) {
  const { ext,mime } = format(name)
  const header = bytes.subarray(0,12).toString('latin1')
  check(bytes.length > 0 && bytes.length <= 20*1024**2,'文件必须在 1 B 到 20 MB 之间',413,'SIZE')
  if (ext === 'pdf') check(header.startsWith('%PDF-'),'PDF 文件头无效')
  else if (ext === 'txt') {
    check(bytes.length <= 2*1024**2 && !bytes.includes(0),'需要 UTF-8 文本，最大 2 MB')
    decode(bytes)
  } else if (mime.startsWith('image/')) {
    const { type,width,height } = imageSize(bytes)
    check(type === (ext==='jpeg'?'jpg':ext) && width*height>0 && width*height<=16000000,'图片格式错误或超过 1600 万像素')
    return { mime,width,height }
  } else if (mime.startsWith('audio/')) {
    const magic = {
      wav:header.startsWith('RIFF') && header.endsWith('WAVE'), ogg:header.startsWith('OggS'),
      m4a:header.slice(4,8)==='ftyp', mp3:header.startsWith('ID3') || (bytes[0]===255 && (bytes[1]&224)===224),
      flac:header.startsWith('fLaC')
    }
    check(magic[ext],'音频文件头无效')
    const { parseBuffer } = await import('music-metadata')
    const { format:f } = await parseBuffer(bytes,{ mimeType:mime, size:bytes.length },{ duration:true, skipCovers:true })
    check(f.numberOfChannels && f.duration>0 && f.duration<=300 && !f.trackInfo?.some(t => t.type===1),
      '需要时长不超过 5 分钟的音频')
    return { mime,durationMs:Math.round(f.duration*1000) }
  } else await office(bytes,ext,false)
  return { mime }
}

function parseXml(source,open,close=()=>{},text=()=>{}) {
  const parser = new SaxesParser()
  parser.on('doctype',() => { throw Error('DTD unsupported') })
  parser.on('opentag',open)
  parser.on('closetag',close)
  parser.on('text',text)
  parser.on('cdata',text)
  parser.write(source).close()
}
function paragraphs(xml) {
  const result = []
  let line = '', inside = false
  parseXml(xml,t => {
    if (t.name.endsWith(':t')) inside=true
    if (/:(br|tab)$/.test(t.name)) line+=' '
  },t => {
    if (t.name.endsWith(':t')) inside=false
    if (t.name.endsWith(':p')) { result.push(line); line='' }
  },s => { if (inside) line += s })
  return result
}
function slideOrder(xml) {
  const rels = new Map(), order = []
  parseXml(xml.get('ppt/_rels/presentation.xml.rels'),({ attributes:a }) => {
    if (a.Id) rels.set(a.Id,a.Target?.replace(/^\/?ppt\//,''))
  })
  parseXml(xml.get('ppt/presentation.xml'),t => {
    if (t.name.endsWith(':sldId')) order.push('ppt/'+rels.get(t.attributes['r:id']))
  })
  return order
}
async function ocr(bytes) {
  const { createWorker } = await import('tesseract.js')
  const langPath = join(dataDir,'ocr')
  await mkdir(langPath,{ recursive:true })
  for (const code of ['chi_sim','eng']) {
    const { default:lang } = await import('@tesseract.js-data/'+code)
    const file = code+'.traineddata.gz'
    await copyFile(join(lang.langPath,'../4.0.0_best_int',file),join(langPath,file))
  }
  const worker = await createWorker('eng+chi_sim',1,{ langPath,cacheMethod:'none',errorHandler:()=>{} })
  try { return (await worker.recognize(bytes)).data }
  finally { await worker.terminate() }
}

export async function extract(name,bytes,progress=()=>{}) {
  const { ext } = format(name)
  const metadata = await inspect(name,bytes)
  const anchors = []
  let length = 0
  function add(locator,text) {
    if (!text.trim()) return
    length += text.length
    check(length<=2000000 && anchors.length<10000,'提取内容超过限制')
    anchors.push({ locator,text:text.trim() })
  }
  if (ext==='pdf') {
    const { getDocument } = await import('pdfjs-dist/legacy/build/pdf.mjs')
    const task = getDocument({ data:new Uint8Array(bytes),isEvalSupported:false,useSystemFonts:false,verbosity:0 })
    try {
      const pdf = await task.promise
      check(pdf.numPages<=500,'PDF 页数超过限制')
      metadata.pages = pdf.numPages
      for (let page=1; page<=pdf.numPages; page++) {
        const content = await (await pdf.getPage(page)).getTextContent()
        add({ page },content.items.map(t => (t.str ?? '')+(t.hasEOL ? '\n':'')).join(''))
        if (page%5===0) progress(Math.floor(10+80*page/pdf.numPages))
      }
    } finally { await task.destroy() }
  } else if (ext==='txt' || ext==='docx') {
    const lines = ext==='txt' ? decode(bytes).split(/\r?\n/) :
      paragraphs((await office(bytes,ext,true)).get('word/document.xml'))
    lines.forEach((line,i) => add({ paragraph:i+1 },line))
    metadata.paragraphs = lines.length
  } else if (ext==='pptx') {
    const xml = await office(bytes,ext,true)
    const order = slideOrder(xml)
    order.forEach((path,i) => add({ slide:i+1 },paragraphs(xml.get(path)).join('\n')))
    metadata.slides = order.length
  } else if (metadata.width) {
    const result = await ocr(bytes)
    add({ page:1,confidence:result.confidence },result.text)
  } else {
    metadata.manualTranscript = true
    return { metadata,anchors }
  }
  check(anchors.length,'未提取到文字，请补充手动证据或上传其他版本')
  return { metadata,anchors }
}
