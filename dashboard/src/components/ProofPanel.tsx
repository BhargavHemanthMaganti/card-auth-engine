import { useMemo, useState } from 'react'
import { Line, LineChart, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { api, type StressResult } from '../lib/api'
import { DECLINE_LABELS } from '../lib/format'
import type { Decision } from '../lib/useLiveFeed'

function percentile(sorted: number[], p: number) {
  if (sorted.length === 0) return 0
  return sorted[Math.min(sorted.length - 1, Math.max(0, Math.ceil((p / 100) * sorted.length) - 1))]
}

/** Right column: how fast decisions are, and the stress test that proves the money is safe. */
export function ProofPanel({
  decisions,
  totals,
  refresh,
}: {
  decisions: Decision[]
  totals: { approved: number; declined: number; duplicates: number }
  refresh: () => void
}) {
  return (
    <section aria-label="Speed and safety" className="space-y-8">
      <Speed decisions={decisions} totals={totals} />
      <StressTest refresh={refresh} />
    </section>
  )
}

function Speed({ decisions, totals }: { decisions: Decision[]; totals: { approved: number; declined: number; duplicates: number } }) {
  const { p50, p99, data } = useMemo(() => {
    const sorted = decisions.map((d) => d.ms).sort((a, b) => a - b)
    return {
      p50: percentile(sorted, 50),
      p99: percentile(sorted, 99),
      data: decisions.map((d, i) => ({ i, ms: d.ms })),
    }
  }, [decisions])

  return (
    <div>
      <h2 className="text-lg font-semibold">How fast it decides</h2>
      <p className="mt-1 text-sm text-ink-soft">
        Time from receiving a swipe to answering, for the last {decisions.length || 'few'} swipes. The target is
        99% under 50 ms.
      </p>
      <dl className="mt-4 grid grid-cols-2 gap-x-6 gap-y-3">
        <div>
          <dt className="text-sm text-ink-soft">Typical (p50)</dt>
          <dd className="text-2xl font-bold tabular-nums">{decisions.length ? `${p50.toFixed(1)} ms` : '–'}</dd>
        </div>
        <div>
          <dt className="text-sm text-ink-soft">Slowest 1% (p99)</dt>
          <dd className={`text-2xl font-bold tabular-nums ${p99 > 50 ? 'text-decline' : ''}`}>
            {decisions.length ? `${p99.toFixed(1)} ms` : '–'}
          </dd>
        </div>
      </dl>
      <div className="mt-3 h-28" aria-hidden>
        {data.length > 1 && (
          <ResponsiveContainer width="100%" height="100%">
            <LineChart data={data} margin={{ top: 6, right: 4, bottom: 0, left: 0 }}>
              <XAxis dataKey="i" hide />
              <YAxis
                tick={{ fontSize: 11, fill: '#4a5565' }}
                width={48}
                tickFormatter={(v: number) => `${v} ms`}
                allowDecimals={false}
                domain={[0, (max: number) => Math.max(10, Math.ceil(max))]}
              />
              <ReferenceLine y={50} stroke="#b3261e" strokeDasharray="4 4" />
              <Tooltip
                formatter={(v: number) => [`${v.toFixed(2)} ms`, 'Decision time']}
                labelFormatter={() => ''}
                contentStyle={{ fontSize: 12, borderRadius: 6 }}
              />
              <Line type="monotone" dataKey="ms" stroke="#2341a5" strokeWidth={1.75} dot={false} isAnimationActive={false} />
            </LineChart>
          </ResponsiveContainer>
        )}
      </div>
      <p className="mt-3 text-sm tabular-nums">
        Since you opened this page: <span className="text-approve">{totals.approved} approved</span>,{' '}
        <span className="text-decline">{totals.declined} declined</span>, {totals.duplicates}{' '}
        {totals.duplicates === 1 ? 'duplicate' : 'duplicates'} caught.
      </p>
    </div>
  )
}

function StressTest({ refresh }: { refresh: () => void }) {
  const [running, setRunning] = useState(false)
  const [result, setResult] = useState<StressResult | null>(null)
  const [error, setError] = useState<string | null>(null)

  async function run() {
    setRunning(true)
    setError(null)
    try {
      setResult(await api.stress(1000))
    } catch (e) {
      setError(e instanceof Error ? e.message : 'The stress test failed')
    } finally {
      setRunning(false)
      refresh()
    }
  }

  return (
    <div className="border-t border-rule pt-6">
      <h2 className="text-lg font-semibold">Try to break it</h2>
      <p className="mt-1 text-sm text-ink-soft">
        Fires 1,000 swipes from 16 threads at once across every card, with about 50 exact duplicates mixed in. Then it
        checks the books.
      </p>
      <button
        onClick={run}
        disabled={running}
        className="mt-4 w-full rounded-md bg-ink px-4 py-3 text-sm font-semibold text-paper hover:bg-cobalt-deep disabled:opacity-70"
      >
        {running ? 'Firing 1,000 swipes…' : 'Run 1,000 swipes at once'}
      </button>
      {error && (
        <p role="alert" className="mt-3 text-sm text-decline">
          {error}
        </p>
      )}
      {result && <StressReport r={result} />}
    </div>
  )
}

function Check({ ok, children }: { ok: boolean; children: React.ReactNode }) {
  return (
    <li className="grid grid-cols-[1.25rem_1fr] gap-x-1">
      <span aria-hidden className={ok ? 'text-approve' : 'text-decline'}>
        {ok ? '✓' : '✗'}
      </span>
      <span>
        {children}
        <span className="sr-only">{ok ? ' (passed)' : ' (failed)'}</span>
      </span>
    </li>
  )
}

function StressReport({ r }: { r: StressResult }) {
  const reasons = Object.entries(r.decline_reasons).sort((a, b) => b[1] - a[1])
  return (
    <div role="status" className="mt-5 space-y-4 text-sm">
      <p className="tabular-nums">
        {r.sent.toLocaleString()} swipes in {(r.elapsed_ms / 1000).toFixed(1)} s ({r.swipes_per_second.toLocaleString()}{' '}
        per second). Typical {r.p50_ms} ms, slowest 1% {r.p99_ms} ms.
      </p>
      <ul className="space-y-1.5">
        <Check ok={r.errors === 0}>
          {r.errors === 0 ? 'Every swipe got an answer' : `${r.errors} swipes failed with an error`}
        </Check>
        <Check ok={r.duplicates_all_got_same_answer}>
          {r.duplicates_sent} duplicates got the same answer as the original
        </Check>
        <Check ok={r.authorizations_created === r.unique_swipes}>
          {r.authorizations_created.toLocaleString()} recorded for {r.unique_swipes.toLocaleString()} unique swipes,
          nothing counted twice
        </Check>
        <Check ok={r.ledger.no_overdrafts}>No account went below zero</Check>
        <Check ok={r.ledger.balanced && r.ledger.cached_balances_match}>
          Books balance to the cent across {r.ledger.transactions.toLocaleString()} ledger transactions
        </Check>
      </ul>
      <div>
        <p>
          <span className="text-approve">{r.approved} approved</span>,{' '}
          <span className="text-decline">{r.declined} declined</span>
          {reasons.length > 0 && ':'}
        </p>
        {reasons.length > 0 && (
          <ul className="mt-1 space-y-0.5 text-ink-soft">
            {reasons.map(([reason, count]) => (
              <li key={reason} className="flex justify-between gap-4 tabular-nums">
                <span>{DECLINE_LABELS[reason as keyof typeof DECLINE_LABELS] ?? reason}</span>
                <span>{count}</span>
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  )
}
