import { afterEach, expect, test, vi } from 'vitest'
import { api, resetCsrf, streamTurn } from '../src/api'

afterEach(() => { vi.unstubAllGlobals(); resetCsrf() })

async function receive(raw: string) {
  const bytes = new TextEncoder().encode(raw)
  const body = new ReadableStream({start(controller) {
    for (const byte of bytes) controller.enqueue(Uint8Array.of(byte))
    controller.close()
  }})
  vi.stubGlobal('fetch', vi.fn()
    .mockResolvedValueOnce(Response.json({headerName:'X-CSRF-TOKEN',token:'synthetic'}))
    .mockResolvedValueOnce(new Response(body)))
  const chunks: string[] = []
  await streamTurn('test','你好','test-id', s => chunks.push(s), new AbortController().signal)
  return chunks
}

const accepted = 'event:accepted\ndata:{"turnId":"fixture"}\n\n'
const delta = 'event:delta\ndata:{"text":"好"}\n\n'
const done = 'event:done\ndata:{"turnId":"fixture"}\n\n'

test('decodes UTF-8 code points, JSON newlines and CRLF frames across byte boundaries', async () => {
  const raw = accepted + 'event:delta\r\ndata:' + JSON.stringify({text:'一行\n二行'}) + '\r\n\r\n' + done
  expect(await receive(raw)).toEqual(['一行\n二行'])
})
test('reports early EOF before the persisted completion event', async () => {
  await expect(receive(accepted + delta)).rejects.toMatchObject({code:'agent_disconnected'})
})


test.each([
  ['body before acceptance', delta + done],
  ['completion without a body', accepted + done],
  ['completion for a different turn', accepted + delta + done.replace('fixture', 'other')],
])('rejects %s', async (_description, wire) => {
  await expect(receive(wire)).rejects.toMatchObject({code: 'stream_failed'})
})

test.each([
  ['7', 7, undefined],
  ['Tue, 01 Jan 2030 00:00:05 GMT', 5, undefined],
  ['unavailable', 0, 'already-recorded'],
])('preserves the server retry contract for %s', async (header, seconds, turnId) => {
  const clock = vi.spyOn(Date, 'now').mockReturnValue(Date.UTC(2030, 0, 1))
  try {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json(
      { code: 'agent_busy', turnId }, { status: 503, headers: { 'Retry-After': String(header) } },
    )))
    await expect(api('/synthetic')).rejects.toMatchObject({ code: 'agent_busy', retryAfter: seconds, turnId })
  } finally { clock.mockRestore() }
})
