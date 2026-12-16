import { AnimatePresence, motion, useReducedMotion } from 'motion/react'
import { useEffect, useState } from 'react'
import { api, type TapResult, type TerminalCard } from './lib/api'
import { DECLINE_LABELS, money, ms } from './lib/format'

/** Shops on the phone terminal. Categories match the dashboard's rules editor. */
const SHOPS = [
  { label: 'Coffee', name: 'Blue Bottle Coffee', mcc: '5812', cents: 450 },
  { label: 'Dinner', name: 'Nopa', mcc: '5812', cents: 8640 },
  { label: 'Ride', name: 'Uber', mcc: '4121', cents: 2310 },
  { label: 'Software', name: 'Figma', mcc: '5817', cents: 4500 },
  { label: 'Groceries', name: 'Whole Foods', mcc: '5411', cents: 6420 },
  { label: 'Bar tab', name: 'The Rusty Nail Bar', mcc: '5813', cents: 3200 },
  { label: 'Flight', name: 'United Airlines', mcc: '4511', cents: 38900 },
  { label: 'Casino', name: 'Lucky Spins Casino', mcc: '7995', cents: 5000 },
]

type Phase = { kind: 'idle' } | { kind: 'paying' } | { kind: 'done'; result: TapResult } | { kind: 'error'; message: string }

function parseDollars(value: string): number | null {
  const v = value.trim().replace(/^\$/, '')
  if (!/^\d+(\.\d{1,2})?$/.test(v)) return null
  const cents = Math.round(Number(v) * 100)
  return cents >= 1 && cents <= 100_000 ? cents : null
}

/**
 * The tap-to-pay page a phone opens from the dashboard's QR code. It calls the same
 * network path as a real swipe, so the receipt prints on the big screen.
 */
export default function PayTerminal() {
  const reduceMotion = useReducedMotion()
  const [cards, setCards] = useState<TerminalCard[] | null>(null)
  const [cardId, setCardId] = useState<string | null>(null)
  const [shop, setShop] = useState(SHOPS[0])
  const [amount, setAmount] = useState((SHOPS[0].cents / 100).toFixed(2))
  const [phase, setPhase] = useState<Phase>({ kind: 'idle' })

  useEffect(() => {
    api
      .terminalCards()
      .then((list) => {
        setCards(list)
        setCardId(list.find((c) => c.status === 'active')?.id ?? list[0]?.id ?? null)
      })
      .catch(() => setCards([]))
  }, [])

  const cents = parseDollars(amount)
  const card = cards?.find((c) => c.id === cardId)

  function pickShop(s: (typeof SHOPS)[number]) {
    setShop(s)
    setAmount((s.cents / 100).toFixed(2))
  }

  async function pay() {
    if (!cardId || cents === null) return
    setPhase({ kind: 'paying' })
    try {
      const result = await api.tap(cardId, cents, { name: shop.name, mcc: shop.mcc })
      navigator.vibrate?.(result.approved ? 60 : [90, 60, 90])
      setPhase({ kind: 'done', result })
    } catch (e) {
      setPhase({ kind: 'error', message: e instanceof Error ? e.message : 'Payment failed' })
    }
  }

  return (
    <div className="mx-auto flex min-h-svh max-w-md flex-col px-4 pt-5 pb-8">
      {/* The terminal's screen */}
      <div className="rounded-2xl bg-ink px-5 pt-4 pb-5 text-paper shadow-[0_18px_30px_-20px_rgb(27_34_48/0.9)]">
        <div className="flex items-center justify-between text-xs text-paper/60">
          <span>Demo card terminal</span>
          <span>No real money</span>
        </div>
        <p className="mt-4 truncate text-sm text-paper/75">{shop.name}</p>
        <p className="font-receipt text-5xl font-semibold tracking-tight tabular-nums">
          {cents !== null ? money(cents) : '$ –'}
        </p>
        <p className="mt-3 truncate text-sm text-paper/75">
          {card ? `${card.cardholder_name}, card ending ${card.last4}` : cards === null ? 'Loading cards…' : 'No cards found'}
        </p>
      </div>

      {/* Card picker */}
      <h2 className="mt-6 mb-2 text-sm font-semibold">Pay with</h2>
      <div className="-mx-4 flex gap-3 overflow-x-auto px-4 py-2" role="radiogroup" aria-label="Card">
        {(cards ?? []).map((c) => (
          <button
            key={c.id}
            role="radio"
            aria-checked={c.id === cardId}
            onClick={() => setCardId(c.id)}
            className={`card-plastic shrink-0 rounded-lg px-3 py-2 text-left text-white transition-opacity ${
              c.id === cardId ? 'ring-3 ring-cobalt ring-offset-2 ring-offset-desk' : 'opacity-60'
            }`}
          >
            <span className="block font-receipt text-sm tracking-widest">•••• {c.last4}</span>
            <span className="block max-w-36 truncate text-xs opacity-90">{c.cardholder_name}</span>
            {c.status !== 'active' && <span className="text-[10px] font-semibold uppercase">{c.status}</span>}
          </button>
        ))}
      </div>

      {/* Shops */}
      <h2 className="mt-6 mb-2 text-sm font-semibold">Where</h2>
      <div className="grid grid-cols-4 gap-2">
        {SHOPS.map((s) => (
          <button
            key={s.label}
            onClick={() => pickShop(s)}
            aria-pressed={s === shop}
            className={`rounded-lg px-1 py-2.5 text-center text-xs font-semibold ${
              s === shop ? 'bg-ink text-paper' : 'bg-paper text-ink'
            }`}
          >
            {s.label}
          </button>
        ))}
      </div>

      <label className="mt-5 block text-sm font-semibold">
        Amount
        <input
          value={amount}
          onChange={(e) => setAmount(e.target.value)}
          inputMode="decimal"
          className="mt-2 w-full rounded-lg border border-rule bg-paper px-3 py-2.5 font-receipt text-lg tabular-nums"
        />
      </label>
      {cents === null && <p className="mt-1 text-sm text-decline">Enter an amount between $0.01 and $1,000.</p>}

      {/* Tap to pay */}
      <button
        onClick={pay}
        disabled={!cardId || cents === null || phase.kind === 'paying'}
        className="relative mx-auto mt-8 grid size-40 place-items-center rounded-full bg-cobalt text-white shadow-[0_14px_30px_-12px_rgb(35_65_165/0.9)] active:scale-95 disabled:opacity-50"
      >
        {phase.kind === 'paying' && !reduceMotion && (
          <>
            <span className="absolute inset-0 rounded-full border-2 border-cobalt motion-safe:animate-ping" aria-hidden />
          </>
        )}
        <span className="flex flex-col items-center gap-1">
          <Contactless />
          <span className="text-base font-bold">{phase.kind === 'paying' ? 'Paying…' : 'Tap to pay'}</span>
        </span>
      </button>

      <AnimatePresence>
        {(phase.kind === 'done' || phase.kind === 'error') && (
          <motion.div
            initial={reduceMotion ? false : { opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={reduceMotion ? undefined : { opacity: 0 }}
            className="fixed inset-0 z-50"
          >
            <Result phase={phase} amount={cents ?? 0} shop={shop.name} onAgain={() => setPhase({ kind: 'idle' })} />
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  )
}

function Result({
  phase,
  amount,
  shop,
  onAgain,
}: {
  phase: Phase
  amount: number
  shop: string
  onAgain: () => void
}) {
  const reduceMotion = useReducedMotion()
  if (phase.kind === 'error') {
    return (
      <Screen tone="bg-ink" onAgain={onAgain} title="Couldn't reach the bank" mark="!">
        <p>{phase.message}</p>
      </Screen>
    )
  }
  if (phase.kind !== 'done') return null
  const r = phase.result
  const byNetwork = r.decided_by === 'network_stand_in'
  const tone = r.approved ? (byNetwork ? 'bg-held' : 'bg-approve') : 'bg-decline'
  return (
    <Screen
      tone={tone}
      onAgain={onAgain}
      title={r.approved ? 'Approved' : 'Declined'}
      mark={
        <motion.span
          initial={reduceMotion ? false : { scale: 0.4, rotate: -20 }}
          animate={{ scale: 1, rotate: 0 }}
          transition={{ type: 'spring', stiffness: 260, damping: 14 }}
          className="block"
        >
          {r.approved ? '✓' : '✕'}
        </motion.span>
      }
    >
      <p className="text-xl font-semibold tabular-nums">
        {money(amount)} at {shop}
      </p>
      {byNetwork ? (
        <p>
          The bank's engine is offline, so the card network decided with its backup rules
          {r.stand_in_reason ? `: ${r.stand_in_reason.toLowerCase()}` : ''}. The bank checks it when it's back.
        </p>
      ) : r.approved ? (
        <p>
          Decided in {ms(r.decision_ms)}.{' '}
          {r.available_after_minor !== undefined && `${money(r.available_after_minor)} left to spend.`}
        </p>
      ) : (
        <p>{r.decline_reason ? DECLINE_LABELS[r.decline_reason] : 'Declined'}.</p>
      )}
      <p className="mt-4 font-semibold">Look at the big screen: your receipt just printed.</p>
    </Screen>
  )
}

function Screen({
  tone,
  title,
  mark,
  children,
  onAgain,
}: {
  tone: string
  title: string
  mark: React.ReactNode
  children: React.ReactNode
  onAgain: () => void
}) {
  return (
    <div role="alert" className={`flex h-full flex-col items-center justify-center px-8 text-center text-white ${tone}`}>
      <div className="grid size-28 place-items-center rounded-full bg-white/20 text-6xl font-bold">{mark}</div>
      <h1 className="mt-6 text-4xl font-extrabold tracking-tight">{title}</h1>
      <div className="mt-3 max-w-xs space-y-2 text-white/90">{children}</div>
      <button onClick={onAgain} className="mt-10 rounded-full bg-white px-8 py-3 font-bold text-ink">
        Pay again
      </button>
    </div>
  )
}

function Contactless() {
  return (
    <svg viewBox="0 0 32 32" className="size-10" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" aria-hidden>
      <path d="M9 11c2.5 3 2.5 7 0 10" />
      <path d="M14 8c4 4.5 4 11.5 0 16" />
      <path d="M19 5c5.5 6.2 5.5 15.8 0 22" />
    </svg>
  )
}
