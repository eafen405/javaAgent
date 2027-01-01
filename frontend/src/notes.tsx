import { useEffect, useRef, useState } from 'react'
import { ArrowLeft, Check, ChevronDown, NotebookPen, Pencil, Plus, ShieldCheck, Trash2 } from 'lucide-react'
import { ApiError, deleteNote, message, saveNote } from './api'
import type { Note, NoteInput, Progress } from './api'
import { Dialog, Failure } from './reader'

type Props = {
  cloud: boolean
  chapters: Progress[]
  notes?: Note[]
  error: string
  retry: () => void
  selected: string[]
  toggle: (id: string) => void
  change: (id: string, saved?: Note) => void
  close: () => void
}

type View = { mode: 'list' } | { mode: 'edit'; note?: Note } | { mode: 'delete'; note: Note }

export function Notebook({ cloud, chapters, notes, error, retry, selected, toggle, change, close }: Props) {
  const [view, setView] = useState<View>({ mode: 'list' })
  const [pending, setPending] = useState(false)
  const [failure, setFailure] = useState('')
  const request = useRef<AbortController | null>(null)
  useEffect(() => () => request.current?.abort(), [])

  function back() {
    setFailure('')
    setView({ mode: 'list' })
  }

  function cancel() {
    back()
    if (!pending) return
    request.current?.abort()
    setPending(false)
    // The server may have committed before the abort reached it.
    retry()
    setFailure('已停止等待，请核对手记是否已更新。')
  }

  async function submit(input?: NoteInput) {
    if (pending || view.mode === 'list') return
    const controller = new AbortController()
    request.current = controller
    setPending(true)
    setFailure('')
    try {
      if (view.mode === 'delete') {
        await deleteNote(view.note.noteId, controller.signal)
        if (!controller.signal.aborted) change(view.note.noteId)
      } else if (input) {
        const saved = await saveNote(input, view.note?.noteId, controller.signal)
        if (!controller.signal.aborted) change(saved.noteId, saved)
      }
      if (!controller.signal.aborted) back()
    } catch (err) {
      if (controller.signal.aborted) return
      if (err instanceof ApiError && err.status === 404 && view.note) {
        change(view.note.noteId)
        back()
      }
      setFailure(message(err))
    } finally {
      if (!controller.signal.aborted) setPending(false)
    }
  }

  const icon = <NotebookPen size={20} />
  if (view.mode === 'delete') return <Dialog title="删除手记" icon={<Trash2 size={20} />} close={cancel}
    footer={<>
      <button onClick={cancel}>取消</button>
      <button className="primary danger" disabled={pending} onClick={() => void submit()}>
        <Trash2 size={16} />{pending ? '删除中…' : '确认删除'}
      </button>
    </>}>
    <p>确定删除《{view.note.title}》？删除后无法恢复。</p>
    {failure && <Failure error={failure} />}
  </Dialog>

  if (view.mode === 'edit') return <Dialog title={view.note ? '编辑手记' : '新建手记'} icon={icon}
    close={cancel} footer={<>
      <button onClick={cancel}>取消</button>
      <button className="primary" form="editor" disabled={pending} type="submit">
        <Check size={17} />{pending ? '保存中…' : '保存手记'}
      </button>
    </>}>
    <form id="editor" onSubmit={event => {
      event.preventDefault()
      const form = new FormData(event.currentTarget)
      const title = String(form.get('title')).trim()
      const text = String(form.get('text')).trim()
      if (!title || !text) return setFailure('标题和正文都不能为空。')
      void submit({ title, text, requiredProgressId: String(form.get('progress')) })
    }}>
      <label>标题<input name="title" defaultValue={view.note?.title} required maxLength={100}
        disabled={pending} placeholder="手记标题" /></label>
      <label>正文<textarea name="text" defaultValue={view.note?.text} required maxLength={4000}
        disabled={pending} placeholder="记录线索或推测…" rows={7} /></label>
      <label className="select">最早可见进度
        <select name="progress" disabled={pending} defaultValue={view.note?.requiredProgressId ?? chapters.at(-1)?.progressId}>
          {chapters.map(c => <option key={c.progressId} value={c.progressId}>{c.label}</option>)}
        </select><ChevronDown size={14} />
      </label>
      {failure && <Failure error={failure} />}
    </form>
  </Dialog>

  return <Dialog title="研究手记" icon={icon} close={close} footer={<>
    <button className="back" onClick={close}><ArrowLeft size={17} />返回问答</button>
    <button className="primary" disabled={!notes} onClick={() => { setFailure(''); setView({ mode: 'edit' }) }}>
      <Plus size={17} />新建手记
    </button>
  </>}>
    <p className="notice"><ShieldCheck size={17} />
      {cloud ? '仅勾选的手记会在本次查证时发送给云端模型。' : '勾选仅对本次查证有效。样例不会将手记发送给云端模型。'}
    </p>
    {failure && <Failure error={failure} />}
    {error ? <Failure error={error} retry={retry} /> : !notes ? <p role="status">正在加载手记…</p>
      : !notes.length ? <div className="empty"><NotebookPen size={30} />当前进度暂无手记</div>
      : <ul className="notes">{notes.map(note => <li key={note.noteId}>
        <label className="entry">
          <input type="checkbox" checked={selected.includes(note.noteId)} onChange={() => toggle(note.noteId)}
            aria-label={`本次选用：${note.title}`} />
          <span><strong>{note.title}</strong><span className="excerpt">{note.text}</span>
            <span className="meta">{chapters.find(c => c.progressId === note.requiredProgressId)?.label}</span>
          </span>
        </label>
        <button className="icon" title="编辑手记" aria-label={`编辑手记：${note.title}`}
          onClick={() => { setFailure(''); setView({ mode: 'edit', note }) }}><Pencil size={16} /></button>
        <button className="icon remove" title="删除手记" aria-label={`删除手记：${note.title}`}
          onClick={() => { setFailure(''); setView({ mode: 'delete', note }) }}><Trash2 size={16} /></button>
      </li>)}</ul>}
  </Dialog>
}
