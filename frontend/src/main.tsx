import { useEffect, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { ArrowUpRight, BookOpen, ChevronDown, FileText, FlaskConical, Leaf, ListChecks, RotateCcw, Search, Square } from 'lucide-react'
import { investigate, listProgress, offline, sampleQuestion } from './api'
import type { Delta, Outcome, Progress, Tool } from './api'
import './style.css'

const toolNames = { search: '检索资料', readContext: '回读原文', findRelated: '关联查证' }
const labels = { answered: '已有依据', clarify: '需要澄清', insufficient: '证据不足' }

function App() {
  const [chapters, setChapters] = useState<Progress[]>([])
  const [progress, setProgress] = useState('')
  const [question, setQuestion] = useState(sampleQuestion)
  const [tools, setTools] = useState<Tool[]>([])
  const [paragraphs, setParagraphs] = useState<Delta[]>([])
  const [outcome, setOutcome] = useState<Outcome>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const current = useRef<AbortController | null>(null)

  function reset() {
    current.current?.abort()
    setBusy(false)
    setTools([])
    setParagraphs([])
    setError('')
    setOutcome(undefined)
  }

  async function run(text: string, id: string) {
    reset()
    const request = new AbortController()
    current.current = request
    setBusy(true)
    try {
      const result = await investigate(text.trim(), id, request.signal, event => {
        if (event.type === 'tool') setTools(items => [...items, event.data])
        else setParagraphs(items => [...items, event.data])
      })
      if (!request.signal.aborted) setOutcome(result)
    } catch (err) {
      if (!request.signal.aborted) setError(err instanceof Error ? err.message : '查证失败')
    } finally {
      if (!request.signal.aborted) setBusy(false)
    }
  }

  useEffect(() => {
    listProgress().then(items => {
      setChapters(items)
      setProgress(items[0].progressId)
    }).catch(() => setError('暂时无法加载剧情进度。'))
    return () => current.current?.abort()
  }, [])

  return <>
    <header>
      <div className="brand"><Leaf size={23} /><strong>虚空终端</strong><span>Akasha</span></div>
      <span className="mode"><FlaskConical size={15} />{offline ? '离线样例' : '联调样例'}</span>
    </header>
    <main>
      <section className="case">
        <div className="eyebrow"><BookOpen size={17} /> 原创档案 / 01</div>
        <h1>灯塔疑云</h1>
        <p>昨夜，码头上的人没能看见灯光。</p>
      </section>
      <form onSubmit={e => { e.preventDefault(); if (!busy && progress && question.trim()) void run(question, progress) }}>
        <div className="query">
          <Search size={21} />
          <input aria-label="查证问题" value={question} maxLength={2000} placeholder="想查证什么？"
            onChange={e => { reset(); setQuestion(e.target.value) }} />
          {question !== sampleQuestion && <button type="button" title="恢复样例问题" aria-label="恢复样例问题"
            onClick={() => { reset(); setQuestion(sampleQuestion) }}><RotateCcw size={18} /></button>}
        </div>
        <div className="actions">
          <label><BookOpen size={16} />剧情进度
            <select aria-label="剧情进度" value={progress} disabled={!chapters.length}
              onChange={e => { reset(); setProgress(e.target.value) }}>
              {chapters.map(c => <option key={c.progressId} value={c.progressId}>{c.label}</option>)}
            </select><ChevronDown size={14} />
          </label>
          {busy ? <button type="button" className="primary" onClick={reset}><Square size={14} />停止</button>
            : <button className="primary" type="submit" disabled={!question.trim() || !progress}>查证<ArrowUpRight size={17} /></button>}
        </div>
      </form>
      {error && <div role="alert">{error}<button onClick={() => progress ? void run(question, progress) : location.reload()}>重试</button></div>}
      {(busy || outcome || paragraphs.length > 0) && <section className="result" aria-live="polite">
        <h2><ListChecks size={20} />查证记录{outcome && <small>{labels[outcome]}</small>}</h2>
        <ol>{tools.map((t, i) => <li key={i}>{toolNames[t.name]} · {t.count} 条</li>)}</ol>
        {paragraphs.map((p, i) => <article key={i}>
          <p>{p.text}</p>
          {p.citations.map(c => <details key={c.passageId}>
            <summary><FileText size={15} />{c.title} · {c.location}<ChevronDown size={14} /></summary>
            <blockquote>{c.speaker && <b>{c.speaker}：</b>}{c.text}</blockquote>
          </details>)}
        </article>)}
      </section>}
    </main>
  </>
}

createRoot(document.getElementById('root')!).render(<App />)
