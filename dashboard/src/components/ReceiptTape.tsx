import { AnimatePresence, motion, useReducedMotion } from 'motion/react'
import { useState } from 'react'
import { api, type RuleCheck } from '../lib/api'
import { clock, DECLINE_LABELS, mccLabel, money, ms, RULE_LABELS } from '../lib/format'
import type { Receipt } from '../lib/useLiveFeed'

/**
 * The hero: every swipe prints a receipt at the top of the tape, the way a card
 * terminal does. Click a receipt to see every rule the engine checked.
 */
export function ReceiptTape({ receipts, connected }: { receipts: Receipt[]; connected: boolean }) {
  return (
    <section aria-labelledby="tape-title" className="flex min-h-0 flex-col">
      <div className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 px-1 pb-3">
        <h2 id="tape-title" className="text-lg font-semibold">
          Every swipe, as it's decided
        </h2>
        <p className="text-sm text-ink-soft">Newest on top. Click one to see why.</p>
      </div>

      {/* Printer slot */}
      <div className="relative z-10 h-4 rounded-t-md bg-ink shadow-[inset_0_-3px_0_rgb(0_0_0/0.45)]" aria-hidden />
      <div
        className="mx-2 -mt-1 flex-1 overflow-y-auto bg-paper pb-6 shadow-[0_1px_0_var(--color-rule)] lg:max-h-[calc(100vh-10rem)]"
        role="log"
        aria-live="polite"
        aria-relevant="additions"
      >
        {receipts.length === 0 ? (
          <EmptyTape connected={connected} />
        ) : (
          <ol>
            <AnimatePresence initial={false}>
              {receipts.map((r) => (
                <ReceiptItem key={r.id} receipt={r} />
              ))}
            </AnimatePresence>
          </ol>
        )}
      </div>
    </section>
  )
}

function EmptyTape({ connected }: { connected: boolean }) {
  return (
    <div className="px-6 py-16 text-center font-receipt text-sm text-ink-soft">
      {connected ? (
        <p>No swipes yet. Swipe a card on the left and its receipt prints here.</p>
      ) : (
        <p>Can't reach the API. Start it with `make run`, then reload this page.</p>
      )}
    </div>
  )
}

function ReceiptItem({ receipt: r }: { receipt: Receipt }) {
  const reduceMotion = useReducedMotion()
  const [open, setOpen] = useState(false)
  const [rules, setRules] = useState<RuleCheck[] | null>(null)
  const [rulesError, setRulesError] = useState(false)

  async function toggle() {
    const next = !open
    setOpen(next)
    if (next && !rules) {
      try {
        setRules((await api.authorization(r.id)).rules_evaluated)
      } catch {
        setRulesError(true)
      }
    }
  }

  const printing = r.fresh && !reduceMotion
  return (
    <motion.li
      layout={reduceMotion ? false : 'position'}
      initial={printing ? { clipPath: 'inset(0 0 100% 0)', y: -24 } : false}
      animate={{ clipPath: 'inset(0 0 0% 0)', y: 0 }}
      transition={{ duration: 0.45, ease: [0.2, 0.7, 0.2, 1] }}
      className="font-receipt text-[13px] leading-5"
    >
      <button
        type="button"
        onClick={toggle}
        aria-expanded={open}
        className="block w-full px-6 pt-4 pb-3 text-left hover:bg-desk/30"
      >
        <div className="flex items-baseline justify-between gap-4">
          <span className="truncate font-semibold uppercase">{r.merchant}</span>
          <span className="shrink-0 text-[15px] font-semibold tabular-nums">{money(r.amount, r.currency)}</span>
        </div>
        <div className="flex justify-between gap-4 text-ink-soft">
          <span>
            {mccLabel(r.mcc)} ({r.mcc})
          </span>
          <span className="tabular-nums">{clock(r.at)}</span>
        </div>
        <div className="truncate text-ink-soft">
          {[r.cardLast4 && `Card ending ${r.cardLast4}`, r.cardholder].filter(Boolean).join(', ')}
        </div>

        <div className="mt-3 flex items-center justify-between gap-3">
          <span
            className={`stamp inline-block border-2 px-2 py-0.5 text-[13px] font-semibold ${
              r.approved ? 'border-approve text-approve' : 'border-decline text-decline'
            }`}
          >
            {r.approved ? 'APPROVED' : 'DECLINED'}
          </span>
          <span className="text-right text-ink-soft tabular-nums">decided in {ms(r.decisionMs)}</span>
        </div>

        {!r.approved && r.declineReason && <p className="mt-2 text-decline">{DECLINE_LABELS[r.declineReason]}</p>}
        {r.approved && r.availableAfter !== undefined && (
          <p className="mt-2 text-ink-soft">
            <span className="text-held">Held {money(r.amount, r.currency)}</span>, leaving{' '}
            {money(r.availableAfter, r.currency)} to spend.
          </p>
        )}
        {r.afterwards.map((line, i) => (
          <p key={i} className="text-ink">
            {line}
          </p>
        ))}
        {r.duplicates > 0 && (
          <p className="mt-1 text-cobalt">
            Sent again {r.duplicates === 1 ? 'once' : `${r.duplicates} times`}: same answer, no second hold.
          </p>
        )}
      </button>

      <AnimatePresence initial={false}>
        {open && (
          <motion.div
            initial={reduceMotion ? false : { height: 0, opacity: 0 }}
            animate={{ height: 'auto', opacity: 1 }}
            exit={reduceMotion ? undefined : { height: 0, opacity: 0 }}
            className="overflow-hidden"
          >
            <RuleList rules={rules} error={rulesError} />
          </motion.div>
        )}
      </AnimatePresence>
      <div className="perforation" aria-hidden />
    </motion.li>
  )
}

function RuleList({ rules, error }: { rules: RuleCheck[] | null; error: boolean }) {
  if (error) return <p className="px-6 pb-3 text-decline">Couldn't load the rules for this swipe.</p>
  if (!rules) return <p className="px-6 pb-3 text-ink-soft">Loading rules…</p>
  return (
    <div className="mx-6 mb-4 border-t border-dashed border-rule pt-3">
      <p className="mb-2 text-ink-soft">Rules checked, in order. The engine stops at the first failure.</p>
      <ul className="space-y-1.5">
        {rules.map((rule) => (
          <li key={rule.rule} className="grid grid-cols-[1.25rem_1fr] gap-x-1">
            <span aria-hidden className={rule.passed ? 'text-approve' : 'text-decline'}>
              {rule.passed ? '✓' : '✗'}
            </span>
            <span>
              <span className="font-semibold">{RULE_LABELS[rule.rule] ?? rule.rule}</span>
              <span className="sr-only">{rule.passed ? ' passed' : ' failed'}</span>
              {rule.detail && <span className="block text-ink-soft">{rule.detail}</span>}
            </span>
          </li>
        ))}
      </ul>
    </div>
  )
}
