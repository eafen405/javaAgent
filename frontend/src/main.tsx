import { useCallback, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { ArrowUpRight, BookOpen, ChevronDown, ChevronRight, Cloud, FileText, FlaskConical, Leaf, ListChecks,
  NotebookPen, RotateCcw, Search, ShieldCheck, Square, X } from 'lucide-react'
import { ApiError, investigate, listNotes, listProgress, message, sampleQuestion } from './api'
import type { Citation, Delta, Note, Outcome, Progress, Tool } from './api'
import { Notebook } from './notes'
import { Failure, Reader, useLoad } from './reader'
import './style.css'

const toolNames = { search: '检索资料', readContext: '回读原文', findRelated: '关联查证' }
const labels = { answered: '已有依据', clarify: '需要澄清', insufficient: '证据不足' }
const modes = { offline: '离线样例', demo: '联调样例', cloud: '云端查证' }

function App() {
  const { data, error, retry } = useLoad(listProgress)
  const chapters = data?.chapters
  const cloud = data?.mode === 'cloud'
  const [index, setIndex] = useState(0)
  const [question, setQuestion] = useState<string>()
  const lighthouse = data?.lighthouse ?? false
  const progress = chapters?.[index].progressId
  const progressSelect = useRef<HTMLSelectElement>(null)
  useLayoutEffect(() => { progressSelect.current?.focus({ preventScroll: true }) }, [index])

  return <>
    <header>
      <div className="brand"><Leaf size={23} /><strong>虚空终端</strong><span>Akasha</span></div>
      {data && <span className="mode">{cloud ? <Cloud size={16} /> : <FlaskConical size={15} />}{modes[data.mode]}</span>}
    </header>
    <main>
      <section className="case">
        <div className="eyebrow"><BookOpen size={17} />{lighthouse ? '原创档案 / 01' : '剧情档案'}</div>
        <h1>{lighthouse ? '灯塔疑云' : '剧情查证'}</h1>
        {lighthouse && <p>昨夜，码头上的人没能看见灯光。</p>}
      </section>
      {error ? <Failure error={error} retry={retry} /> : !chapters ? <p role="status">正在加载剧情进度…</p>
        : <Workspace key={progress} chapters={chapters} index={index} switchTo={setIndex} progressSelect={progressSelect}
            question={question ?? (lighthouse ? sampleQuestion : '')} setQuestion={setQuestion}
            cloud={cloud} lighthouse={lighthouse} />}
    </main>
  </>
}

type WorkspaceProps = {
  cloud: boolean
  lighthouse: boolean
  chapters: Progress[]; index: number; switchTo: (index: number) => void
  progressSelect: React.RefObject<HTMLSelectElement | null>
  question: string; setQuestion: (text: string) => void
}

// A progress change unmounts this entire scope, including dialogs and pending requests.
function Workspace({ chapters, index, switchTo, progressSelect, question, setQuestion, cloud, lighthouse }: WorkspaceProps) {
  const progress = chapters[index].progressId
  const visible = useMemo(() => chapters.slice(0, index + 1), [chapters, index])
  const loadNotes = useCallback(async (signal: AbortSignal) => {
    const list = await listNotes(progress, signal)
    return list.filter(note => visible.some(c => c.progressId === note.requiredProgressId))
  }, [visible, progress])
  const notes = useLoad(loadNotes)
  const [selected, setSelected] = useState<string[]>([])
  const [notebook, setNotebook] = useState(false)
  const [citation, setCitation] = useState<Citation>()
  const [tools, setTools] = useState<Tool[]>([])
  const [paragraphs, setParagraphs] = useState<Delta[]>([])
  const [outcome, setOutcome] = useState<Outcome>()
  const [busy, setBusy] = useState(false)
  const [stopped, setStopped] = useState(false)
  const [error, setError] = useState('')
  const current = useRef<AbortController | null>(null)
  useLayoutEffect(() => () => current.current?.abort(), [])

  function changeNote(id: string, saved?: Note) {
    setSelected(ids => ids.filter(item => item !== id))
    notes.setData(items => {
      const rest = items?.filter(note => note.noteId !== id) ?? []
      return saved && visible.some(c => c.progressId === saved.requiredProgressId) ? [saved, ...rest] : rest
    })
    setParagraphs(items => items.map(p => ({ ...p, citations: p.citations.filter(c => c.passageId !== `note:${id}`) })))
  }

  function reset() {
    current.current?.abort()
    setBusy(false)
    setStopped(false)
    setTools([])
    setParagraphs([])
    setError('')
    setOutcome(undefined)
  }

  async function run() {
    if (busy || !question.trim()) return
    reset()
    const request = new AbortController()
    current.current = request
    const noteIds = selected.filter(id => notes.data?.some(n => n.noteId === id))
    setSelected([])
    setBusy(true)
    try {
      const result = await investigate({ question: question.trim(), progressId: progress, noteIds }, request.signal, event => {
        if (request.signal.aborted) return
        if (event.type === 'tool') setTools(items => [...items, event.data])
        else setParagraphs(items => [...items, event.data])
      })
      if (!request.signal.aborted) setOutcome(result)
    } catch (err) {
      if (request.signal.aborted) return
      if (err instanceof ApiError && err.status === 404) notes.retry()
      setError(message(err))
    } finally {
      if (!request.signal.aborted) setBusy(false)
    }
  }

  return <>
      <form className="inquiry" onSubmit={e => { e.preventDefault(); void run() }}>
        <div className="query">
          <Search size={21} />
          <input aria-label="查证问题" value={question} maxLength={2000} placeholder="想查证什么？"
            onChange={e => { reset(); setQuestion(e.target.value) }} />
          {lighthouse && question !== sampleQuestion && <button className="icon" type="button" title="恢复样例问题" aria-label="恢复样例问题"
            onClick={() => { reset(); setQuestion(sampleQuestion) }}><RotateCcw size={18} /></button>}
        </div>
        <div className="actions">
          <label className="select"><BookOpen size={16} /><span>剧情进度</span>
            <select ref={progressSelect} aria-label="剧情进度" value={progress} onChange={e => switchTo(e.target.selectedIndex)}>
              {chapters.map(c => <option key={c.progressId} value={c.progressId}>{c.label}</option>)}
            </select><ChevronDown size={14} />
          </label>
          <button className="notebook" type="button" disabled={busy} aria-haspopup="dialog" onClick={() => setNotebook(true)}>
            <NotebookPen size={17} />研究手记{selected.length > 0 && <b>{selected.length}</b>}
          </button>
          {busy ? <button type="button" className="primary" onClick={event => {
            event.preventDefault()
            current.current?.abort()
            setBusy(false)
            setStopped(true)
          }}><Square size={14} />停止</button>
            : <button className="primary" type="submit" disabled={!question.trim()}>查证<ArrowUpRight size={17} /></button>}
        </div>
        {selected.length > 0 && <div className="notice" role="status"><ShieldCheck size={17} />
          {cloud ? `本次查证将把选中的 ${selected.length} 条手记发送给云端模型。`
            : `本次选用 ${selected.length} 条手记。样例不会发送给云端模型。`}
          <button type="button" className="icon" title="取消全部勾选" aria-label="取消全部勾选" onClick={() => setSelected([])}>
            <X size={17} />
          </button>
        </div>}
      </form>
      {error && <Failure error={error} retry={run} />}
      {(busy || stopped || outcome || tools.length > 0 || paragraphs.length > 0) && <section className="result" aria-live="polite">
        <h2><ListChecks size={20} />查证记录<small>{outcome ? labels[outcome] : busy ? '查证中…' : stopped ? '已停止' : '未完成'}</small></h2>
        <ol>{tools.map((t, i) => <li key={i}>{toolNames[t.name]} · {t.count} 条</li>)}</ol>
        {paragraphs.map((p, i) => <article key={i}>
          <p>{p.text}</p>
          {p.citations.map(c => <button key={c.passageId} className="citation" aria-haspopup="dialog" onClick={() => setCitation(c)}>
            {c.sourceType === 'NOTE' ? <NotebookPen size={16} /> : <FileText size={16} />}
            <span>{c.title} · {c.location}</span><ChevronRight size={15} />
          </button>)}
        </article>)}
      </section>}
      {citation && <Reader citation={citation} progress={progress} loadNotes={loadNotes} close={() => setCitation(undefined)} />}
      {notebook && <Notebook cloud={cloud} chapters={visible} notes={notes.data} error={notes.error}
        retry={() => { setSelected([]); notes.retry() }}
        selected={selected} toggle={id => setSelected(ids => ids.includes(id) ? ids.filter(n => n !== id) : [...ids, id])}
        change={changeNote} close={() => setNotebook(false)} />}
  </>
}

createRoot(document.getElementById('root')!).render(<App />)
