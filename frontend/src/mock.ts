import progress from '../../contracts/examples/progress.json'
import passages from '../../contracts/examples/passages.jsonl?raw'
import answer from '../../contracts/examples/answer.sse?raw'
import prologue from '../../contracts/examples/prologue.sse?raw'
import clarify from '../../contracts/examples/clarify.sse?raw'
import { ApiError, sampleQuestion } from './api'
import type { Citation, Note, NoteInput, Question } from './api'

export const chapters = progress
const key = 'akasha.mock.notes.v1'
const unavailable = () => new ApiError('资料不可用。', 404)

function allNotes(): Note[] {
  return JSON.parse(sessionStorage.getItem(key) ?? '[]')
}

function rank(id: string) {
  const index = chapters.findIndex(c => c.progressId === id)
  if (index < 0) throw unavailable()
  return index
}

export function listNotes(progressId: string) {
  return allNotes().filter(n => rank(n.requiredProgressId) <= rank(progressId))
}

export function saveNote(input: NoteInput, id: string | undefined, signal: AbortSignal) {
  signal.throwIfAborted()
  const notes = allNotes()
  if (id && !notes.some(n => n.noteId === id)) throw unavailable()
  const saved = { ...input, noteId: id ?? crypto.randomUUID() }
  sessionStorage.setItem(key, JSON.stringify([saved, ...notes.filter(n => n.noteId !== id)]))
  return saved
}

export function deleteNote(id: string, signal: AbortSignal) {
  signal.throwIfAborted()
  const notes = allNotes()
  if (!notes.some(n => n.noteId === id)) throw unavailable()
  sessionStorage.setItem(key, JSON.stringify(notes.filter(n => n.noteId !== id)))
}

type Row = Citation & {
  documentId: string; sceneId: string; branchId: string; position: number; requiredProgressId: string | null
}
const rows: Row[] = passages.trim().split(/\r?\n/).map(line => JSON.parse(line))

export function readPassage(id: string, progressId: string) {
  const visible = rows.filter(r => r.requiredProgressId && rank(r.requiredProgressId) <= rank(progressId))
  const target = visible.find(r => r.passageId === id)
  if (!target) throw unavailable()
  const scene = visible.filter(r => r.documentId === target.documentId && r.sceneId === target.sceneId
    && r.branchId === target.branchId).sort((a, b) => a.position - b.position)
  const i = scene.indexOf(target)
  return scene.slice(Math.max(0, i - 2), i + 3)
}

export function replay({ question, progressId, noteIds }: Question, signal: AbortSignal) {
  signal.throwIfAborted()
  let stream = question !== sampleQuestion ? clarify : progressId === 'start' ? prologue : answer
  if (noteIds.length) {
    const notes = listNotes(progressId)
    const citations = noteIds.map(id => {
      const note = notes.find(n => n.noteId === id)
      if (!note) throw unavailable()
      return { passageId: `note:${id}`, originId: `note:${id}`, sourceType: 'NOTE',
        title: note.title, location: '研究手记', text: note.text }
    })
    const delta = { text: '本次选中的研究手记提供了个人线索，仍需与原文互证。', citations }
    stream = stream.replace(/^event: done/m, () => `event: delta\ndata: ${JSON.stringify(delta)}\n\nevent: done`)
  }

  // Split UTF-8 bytes independently of event boundaries, just like a network stream.
  const bytes = new TextEncoder().encode(stream)
  const chunkSize = Math.max(173, Math.ceil(bytes.length / 9))
  let offset = 0
  return new Response(new ReadableStream({
    async pull(controller) {
      await new Promise(resolve => setTimeout(resolve, 125))
      if (signal.aborted || !controller.desiredSize) return
      controller.enqueue(bytes.slice(offset, offset + chunkSize))
      offset += chunkSize
      if (offset >= bytes.length) controller.close()
    },
  }), { headers: { 'Content-Type': 'text/event-stream' } })
}
