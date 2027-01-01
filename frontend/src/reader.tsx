import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { ArrowLeft, BookOpen, ExternalLink, NotebookPen, Quote, RotateCcw, X } from 'lucide-react'
import { ApiError, message, readPassage } from './api'
import type { Citation, Note } from './api'

export function useLoad<T>(load: (signal: AbortSignal) => Promise<T>) {
  const [data, setData] = useState<T>()
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    const request = new AbortController()
    load(request.signal).then(value => {
      if (!request.signal.aborted) setData(value)
    }).catch(err => {
      if (!request.signal.aborted) setError(message(err))
    })
    return () => request.abort()
  }, [load, attempt])
  function retry() {
    setData(undefined)
    setError('')
    setAttempt(n => n + 1)
  }
  return { data, setData, error, retry }
}

export function Failure({ error, retry }: { error: string; retry?: () => void }) {
  return <div role="alert">{error}
    {retry && <button type="button" onClick={retry}><RotateCcw size={15} />重试</button>}
  </div>
}

type DialogProps = {
  title: string; icon: ReactNode; children: ReactNode; close: () => void; footer?: ReactNode
}

export function Dialog({ title, icon, close, children, footer }: DialogProps) {
  const dialog = useRef<HTMLDialogElement>(null)
  const heading = useRef<HTMLHeadingElement>(null)
  useLayoutEffect(() => {
    const element = dialog.current!
    const origin = document.activeElement
    const y = window.scrollY
    element.showModal()
    return () => {
      element.close()
      if (origin instanceof HTMLElement) origin.focus({ preventScroll: true })
      window.scrollTo(0, y)
    }
  }, [])
  useLayoutEffect(() => {
    const target = dialog.current?.querySelector<HTMLInputElement>('input[name=title]') ?? heading.current
    target?.focus({ preventScroll: true })
  }, [title])

  return <dialog ref={dialog} aria-labelledby="panel-title" onCancel={event => {
    event.preventDefault()
    close()
  }}>
    <div className="panel-top">
      <h2 id="panel-title" ref={heading} tabIndex={-1}>{icon}{title}</h2>
      <button className="icon" aria-label="关闭" title="关闭" onClick={close}><X size={20} /></button>
    </div>
    <div className="panel-content" key={title} tabIndex={0} role="region" aria-label={title}>{children}</div>
    <div className="panel-bottom">{footer ?? <button className="back" onClick={close}>
      <ArrowLeft size={17} />返回问答
    </button>}</div>
  </dialog>
}

type ReaderProps = {
  citation: Citation; progress: string; close: () => void
  loadNotes: (signal: AbortSignal) => Promise<Note[]>
}

export function Reader({ citation, progress, loadNotes, close }: ReaderProps) {
  const { passageId, sourceType } = citation
  const isNote = sourceType === 'NOTE'
  const target = useRef<HTMLElement>(null)
  const { data, error, retry } = useLoad(useCallback(async (signal: AbortSignal) => {
    if (isNote) {
      const note = (await loadNotes(signal)).find(n => `note:${n.noteId}` === passageId)
      if (!note) throw new ApiError('资料不可用。')
      return [{ ...citation, title: note.title, text: note.text, sourceUrl: undefined }]
    }
    const scene = await readPassage(passageId, progress, signal)
    if (!scene.some(p => p.passageId === passageId) || scene.some(p => p.sourceType === 'NOTE' || p.passageId.startsWith('note:'))) {
      throw new ApiError('资料不可用。')
    }
    return scene
  }, [citation, isNote, passageId, progress, loadNotes]))
  const source = data?.find(p => p.passageId === passageId)
  useLayoutEffect(() => {
    target.current?.scrollIntoView({ block: 'nearest' })
  }, [data])

  return <Dialog title={isNote ? '研究手记' : '原文阅读'} close={close}
    icon={isNote ? <NotebookPen size={20} /> : <BookOpen size={20} />}>
    {error ? <Failure error={error} retry={retry} /> : !source ? <p role="status">正在加载…</p> : <>
      <h3>{source.title}</h3>
      {data?.map(p => {
        const quoted = p.passageId === passageId
        return <section key={p.passageId} className="passage" aria-current={quoted} ref={quoted ? target : null}>
          <div className="meta">{p.location}{quoted && <span><Quote size={13} />引用段落</span>}</div>
          <p>{p.speaker && <b>{p.speaker}：</b>}{p.text}</p>
        </section>
      })}
      {source.sourceUrl?.startsWith('https://') && <a href={source.sourceUrl} target="_blank" rel="noreferrer">
        查看来源<ExternalLink size={15} />
      </a>}
    </>}
  </Dialog>
}
