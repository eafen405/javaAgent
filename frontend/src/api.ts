import { EventSourceParserStream } from 'eventsource-parser/stream'
import sample from '../../contracts/examples/question.json'

export const sampleQuestion = sample.question
export const offline = import.meta.env.MODE === 'mock'
export type Progress = { progressId: string; label: string }
export type Citation = {
  passageId: string; originId: string; sourceType: string; title: string
  location: string; text: string; speaker?: string; sourceUrl?: string
}
export type Tool = { name: 'search' | 'readContext' | 'findRelated'; count: number }
export type Delta = { text: string; citations: Citation[] }
export type Outcome = 'answered' | 'clarify' | 'insufficient'
type Update = { type: 'tool'; data: Tool } | { type: 'delta'; data: Delta }

export async function listProgress(): Promise<Progress[]> {
  if (offline) return (await import('../../contracts/examples/progress.json')).default
  const response = await fetch('/api/v1/progress')
  if (!response.ok) throw new Error('剧情进度加载失败')
  return response.json()
}

async function replay(question: string, progressId: string) {
  const example = question !== sampleQuestion
    ? await import('../../contracts/examples/clarify.sse?raw')
    : progressId === 'start'
      ? await import('../../contracts/examples/prologue.sse?raw')
      : await import('../../contracts/examples/answer.sse?raw')
  return new Response(example.default, { headers: { 'Content-Type': 'text/event-stream' } })
}

export async function investigate(question: string, progressId: string, signal: AbortSignal,
                                  update: (event: Update) => void): Promise<Outcome> {
  const response = offline ? await replay(question, progressId) : await fetch('/api/v1/inquiries', {
    method: 'POST', signal,
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream, application/json' },
    body: JSON.stringify({ question, progressId, noteIds: [] }),
  })
  if (!response.ok) {
    const problem = await response.json().catch(() => null)
    throw new Error(problem?.message || '暂时无法查证，请重试。')
  }
  if (!response.body) throw new Error('没有收到查证结果。')
  const reader = response.body.pipeThrough(new TextDecoderStream())
    .pipeThrough(new EventSourceParserStream()).getReader()
  try {
    while (true) {
      const { done, value } = await reader.read()
      signal.throwIfAborted()
      if (done) throw new Error('查证中断，已保留收到的内容。')
      const data = JSON.parse(value.data)
      switch (value.event) {
        case 'tool': update({ type: 'tool', data }); break
        case 'delta': update({ type: 'delta', data }); break
        case 'done': return data.outcome
        case 'error': throw new Error(data.message)
      }
    }
  } finally {
    await reader.cancel().catch(() => {})
  }
}
