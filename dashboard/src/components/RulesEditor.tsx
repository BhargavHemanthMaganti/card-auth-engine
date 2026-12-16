import { useState } from 'react'
import { api, type Card } from '../lib/api'
import { MCC_LABELS } from '../lib/format'

type ChipState = 'any' | 'only' | 'never'

const NEXT: Record<ChipState, ChipState> = { any: 'only', only: 'never', never: 'any' }

const toDollars = (cents?: number) => (cents === undefined ? '' : String(cents / 100))

function toCents(value: string): number | null | 'invalid' {
  const trimmed = value.trim()
  if (trimmed === '') return null
  if (!/^\d+(\.\d{1,2})?$/.test(trimmed)) return 'invalid'
  const cents = Math.round(Number(trimmed) * 100)
  return cents > 0 ? cents : 'invalid'
}

/**
 * Edit a card's spending rules in place. Tap a category to cycle it between
 * "any", "only these" (allowed list) and "never" (blocked list).
 */
export function RulesEditor({ card, onSaved, onCancel }: { card: Card; onSaved: () => void; onCancel: () => void }) {
  const c = card.controls
  const [perTxn, setPerTxn] = useState(toDollars(c.per_txn_limit_minor))
  const [monthly, setMonthly] = useState(toDollars(c.monthly_limit_minor))
  const [chips, setChips] = useState<Record<string, ChipState>>(() =>
    Object.fromEntries(
      Object.keys(MCC_LABELS).map((mcc) => [
        mcc,
        c.allowed_mccs?.includes(mcc) ? 'only' : c.blocked_mccs?.includes(mcc) ? 'never' : 'any',
      ]),
    ),
  )
  const [error, setError] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)

  async function save(e: React.FormEvent) {
    e.preventDefault()
    const perTxnCents = toCents(perTxn)
    const monthlyCents = toCents(monthly)
    if (perTxnCents === 'invalid' || monthlyCents === 'invalid') {
      setError('Limits must be dollar amounts like 200 or 49.99, or left empty for no limit.')
      return
    }
    const only = Object.keys(chips).filter((m) => chips[m] === 'only')
    const never = Object.keys(chips).filter((m) => chips[m] === 'never')
    setSaving(true)
    setError(null)
    try {
      await api.setControls(card.id, {
        per_txn_limit_minor: perTxnCents ?? undefined,
        monthly_limit_minor: monthlyCents ?? undefined,
        allowed_mccs: only.length ? only : undefined,
        blocked_mccs: never.length ? never : undefined,
      })
      onSaved()
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Couldn’t save the rules')
    } finally {
      setSaving(false)
    }
  }

  return (
    <form onSubmit={save} className="space-y-4 rounded-lg bg-paper p-4 text-sm">
      <div className="grid grid-cols-2 gap-3">
        <label className="block">
          <span className="text-ink-soft">Per purchase ($)</span>
          <input
            value={perTxn}
            onChange={(e) => setPerTxn(e.target.value)}
            inputMode="decimal"
            placeholder="No limit"
            className="mt-1 w-full rounded-md border border-rule bg-white px-2.5 py-1.5 tabular-nums"
          />
        </label>
        <label className="block">
          <span className="text-ink-soft">Per month ($)</span>
          <input
            value={monthly}
            onChange={(e) => setMonthly(e.target.value)}
            inputMode="decimal"
            placeholder="No limit"
            className="mt-1 w-full rounded-md border border-rule bg-white px-2.5 py-1.5 tabular-nums"
          />
        </label>
      </div>
      <fieldset>
        <legend className="text-ink-soft">Categories: tap to cycle any, only, never</legend>
        <div className="mt-2 flex flex-wrap gap-1.5">
          {Object.entries(MCC_LABELS).map(([mcc, label]) => {
            const state = chips[mcc]
            return (
              <button
                type="button"
                key={mcc}
                onClick={() => setChips((s) => ({ ...s, [mcc]: NEXT[s[mcc]] }))}
                aria-label={`${label}: ${state === 'any' ? 'any' : state === 'only' ? 'allowed only' : 'blocked'}`}
                className={`rounded-full border px-2.5 py-1 text-xs font-medium ${
                  state === 'only'
                    ? 'border-approve bg-approve text-white'
                    : state === 'never'
                      ? 'border-decline bg-white text-decline line-through'
                      : 'border-rule bg-white text-ink'
                }`}
              >
                {label}
              </button>
            )
          })}
        </div>
      </fieldset>
      {error && (
        <p role="alert" className="text-decline">
          {error}
        </p>
      )}
      <div className="flex gap-2">
        <button type="submit" disabled={saving} className="rounded-md bg-ink px-3 py-2 font-semibold text-paper disabled:opacity-60">
          {saving ? 'Saving…' : 'Save rules'}
        </button>
        <button type="button" onClick={onCancel} className="rounded-md px-3 py-2 text-ink-soft hover:bg-desk">
          Cancel
        </button>
      </div>
    </form>
  )
}
