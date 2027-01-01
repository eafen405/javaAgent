import { EventSourceParserStream } from 'eventsource-parser/stream'
import sample from '../../contracts/examples/question.json'

export const sampleQuestion = sample.question
const offline = import.meta.env.MODE === 'mock'
export type Mode = 'offline' | 'demo' | 'cloud'
export type Progress = { progressId: string; label: string }
export type NoteInput = { title: string; text: string; requiredProgressId: string }
export type Note = NoteInput & { noteId: string }
export type Question = { question: string; progressId: string; noteIds: string[] }
export type Citation = {
  passageId: string; originId: string; sourceType: string; title: string
  location: string; text: string; speaker?: string; sourceUrl?: string
}
export type Tool = { name: 'search' | 'readContext' | 'findRelated'; count: number }
export type Delta = { text: string; citations: Citation[] }
export type Outcome = 'answered' | 'clarify' | 'insufficient'
type Update = { type: 'tool'; data: Tool } | { type: 'delta'; data: Delta }

export class ApiError extends Error {
  constructor(message: string, readonly status?: number) { super(message) }
}

export function message(error: unknown) {
  return error instanceof ApiError ? error.message : '请求失败，请检查连接后重试。'
}

async function request(path: string, signal: AbortSignal, method = 'GET', body?: Question | NoteInput) {
  const response = await fetch(`/api/v1${path}`, {
    method, signal, cache: 'no-store', body: JSON.stringify(body),
    headers: {
      Accept: path === '/inquiries' ? 'text/event-stream, application/json' : 'application/json',
      ...(body && { 'Content-Type': 'application/json' }),
    },
  })
  if (!response.ok) {
    const problem = await response.json().catch(() => null)
    throw new ApiError(response.status === 404 ? '资料不可用。' : problem?.message || '请求失败，请重试。', response.status)
  }
  return response
}

export async function listProgress(signal: AbortSignal): Promise<{ chapters: Progress[]; mode: Mode; lighthouse: boolean }> {
  if (offline) return { chapters: (await import('./mock')).chapters, mode: 'offline', lighthouse: true }
  const response = await request('/progress', signal)
  const chapters = await response.json()
  if (!Array.isArray(chapters) || !chapters.length) throw new ApiError('暂时没有可用的剧情进度。')
  return {
    chapters,
    mode: response.headers.get('X-Akasha-Mode') === 'cloud' ? 'cloud' : 'demo',
    lighthouse: response.headers.get('X-Akasha-Corpus') !== 'custom',
  }
}

export async function listNotes(progressId: string, signal: AbortSignal): Promise<Note[]> {
  if (offline) return (await import('./mock')).listNotes(progressId)
  return (await request(`/notes?progressId=${encodeURIComponent(progressId)}`, signal)).json()
}

export async function saveNote(input: NoteInput, id: string | undefined, signal: AbortSignal): Promise<Note> {
  if (offline) return (await import('./mock')).saveNote(input, id, signal)
  const path = id ? `/notes/${encodeURIComponent(id)}` : '/notes'
  return (await request(path, signal, id ? 'PUT' : 'POST', input)).json()
}

export async function deleteNote(id: string, signal: AbortSignal) {
  if (offline) return (await import('./mock')).deleteNote(id, signal)
  await request(`/notes/${encodeURIComponent(id)}`, signal, 'DELETE')
}

export async function readPassage(id: string, progressId: string, signal: AbortSignal): Promise<Citation[]> {
  if (offline) return (await import('./mock')).readPassage(id, progressId)
  return (await request(`/passages/${encodeURIComponent(id)}?progressId=${encodeURIComponent(progressId)}`, signal)).json()
}

export async function investigate(input: Question, signal: AbortSignal, update: (event: Update) => void): Promise<Outcome> {
  const response = offline ? (await import('./mock')).replay(input, signal)
    : await request('/inquiries', signal, 'POST', input)
  if (!response.body || response.status !== 200) throw new ApiError('没有收到查证结果。')
  const reader = response.body.pipeThrough(new TextDecoderStream(), { signal })
    .pipeThrough(new EventSourceParserStream()).getReader()
  let hasAnswer = false
  try {
    while (true) {
      const { done, value } = await reader.read()
      signal.throwIfAborted()
      if (done) break
      const data = JSON.parse(value.data)
      switch (value.event) {
        case 'tool': update({ type: 'tool', data }); break
        case 'delta': {
          // Do not render even the title of a note outside this question's grant.
          data.citations = data.citations.filter((c: Citation) => c.sourceType === 'NOTE'
            ? input.noteIds.some(id => c.passageId === `note:${id}`)
            : !c.passageId.startsWith('note:'))
          update({ type: 'delta', data })
          hasAnswer = true
          break
        }
        case 'done':
          if (!hasAnswer || !['answered', 'clarify', 'insufficient'].includes(data.outcome)) {
            throw new ApiError('查证结果不完整。')
          }
          return data.outcome
        case 'error': throw new ApiError(data.message || '查证失败。')
      }
    }
  } catch (error) {
    if (error instanceof ApiError || signal.aborted) throw error
  } finally {
    await reader.cancel().catch(() => {})
  }
  throw new ApiError('查证中断，已保留收到的内容。')
}
