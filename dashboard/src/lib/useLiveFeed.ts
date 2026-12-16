import { useCallback, useEffect, useRef, useState } from 'react'
import { api, subscribe, type AuthStatus, type AuthorizationView, type DeclineReason, type SwipeEvent } from './api'
import { money } from './format'

/** One printed receipt on the tape. */
export interface Receipt {
  id: string
  cardId: string
  cardLast4?: string
  cardholder?: string
  merchant: string
  mcc: string
  amount: number
  currency: string
  approved: boolean
  declineReason?: DeclineReason
  status: AuthStatus
  decisionMs?: number
  availableAfter?: number
  at: string
  /** What happened after the decision: final charge, cancel, refund, expiry. */
  afterwards: string[]
  /** How many times the network re-sent this exact swipe. */
  duplicates: number
  fresh: boolean
}

export interface Decision {
  ms: number
  approved: boolean
}

const MAX_RECEIPTS = 60
const MAX_DECISIONS = 120

function fromView(v: AuthorizationView): Receipt {
  const afterwards: string[] = []
  if (v.captured_minor > 0) afterwards.push(`Charged ${money(v.captured_minor, v.currency)}`)
  if (v.refunded_minor > 0) afterwards.push(`Refunded ${money(v.refunded_minor, v.currency)}`)
  if (v.status === 'reversed') afterwards.push('Cancelled before charging')
  if (v.status === 'expired') afterwards.push('Never charged, hold expired')
  return {
    id: v.id,
    cardId: v.card_id,
    cardLast4: v.card_last4,
    cardholder: v.cardholder_name,
    merchant: v.merchant_name,
    mcc: v.mcc,
    amount: v.amount_minor,
    currency: v.currency,
    approved: v.approved,
    declineReason: v.decline_reason,
    status: v.status,
    decisionMs: v.decision_ms,
    availableAfter: v.available_after_minor,
    at: v.created_at,
    afterwards,
    duplicates: 0,
    fresh: false,
  }
}

function afterwardsLine(e: SwipeEvent, original?: Receipt): string {
  const amount = money(e.amount_minor, e.currency)
  switch (e.kind) {
    case 'capture': {
      const tip = original && e.amount_minor > original.amount ? e.amount_minor - original.amount : 0
      return tip > 0 ? `Charged ${amount}, including a ${money(tip, e.currency)} tip` : `Charged ${amount}`
    }
    case 'reversal':
      return `Cancelled, ${amount} released`
    case 'refund':
      return `Refunded ${amount}`
    case 'expiry':
      return 'Never charged, hold expired'
    default:
      return ''
  }
}

/**
 * Keeps the receipt tape in sync with the server: loads recent swipes, then applies
 * live events. Events are batched every 120 ms so a 1,000-swipe stress test doesn't
 * re-render the page 1,000 times.
 */
export function useLiveFeed(onAnyEvent: () => void) {
  const [receipts, setReceipts] = useState<Receipt[]>([])
  const [decisions, setDecisions] = useState<Decision[]>([])
  const [totals, setTotals] = useState({ approved: 0, declined: 0, duplicates: 0 })
  const [connected, setConnected] = useState(false)
  const queue = useRef<SwipeEvent[]>([])
  const onAnyEventRef = useRef(onAnyEvent)
  onAnyEventRef.current = onAnyEvent

  useEffect(() => {
    api.recent(40).then((views) => setReceipts(views.map(fromView))).catch(() => {})
    return subscribe((e) => queue.current.push(e), setConnected)
  }, [])

  const flush = useCallback(() => {
    const events = queue.current
    if (events.length === 0) return
    queue.current = []
    const animate = events.length <= 6 // a burst prints instantly instead of animating each one

    setReceipts((current) => {
      let next = current.map((r) => (r.fresh ? { ...r, fresh: false } : r))
      for (const e of events) {
        if (e.kind === 'authorization') {
          if (next.some((r) => r.id === e.authorization_id)) continue
          next.unshift({
            id: e.authorization_id,
            cardId: e.card_id,
            cardLast4: e.card_last4,
            cardholder: e.cardholder_name,
            merchant: e.merchant_name,
            mcc: e.mcc,
            amount: e.amount_minor,
            currency: e.currency,
            approved: Boolean(e.approved),
            declineReason: e.decline_reason,
            status: e.status ?? (e.approved ? 'approved' : 'declined'),
            decisionMs: e.decision_ms,
            availableAfter: e.available_after_minor,
            at: e.at,
            afterwards: [],
            duplicates: 0,
            fresh: animate,
          })
        } else {
          next = next.map((r) => {
            if (r.id !== e.authorization_id) return r
            if (e.kind === 'duplicate') return { ...r, duplicates: r.duplicates + 1 }
            return { ...r, status: e.status ?? r.status, afterwards: [...r.afterwards, afterwardsLine(e, r)] }
          })
        }
      }
      return next.slice(0, MAX_RECEIPTS)
    })

    const newDecisions = events
      .filter((e) => e.kind === 'authorization' && e.decision_ms !== undefined)
      .map((e) => ({ ms: Number(e.decision_ms), approved: Boolean(e.approved) }))
    if (newDecisions.length) {
      setDecisions((d) => [...d, ...newDecisions].slice(-MAX_DECISIONS))
    }
    setTotals((t) => ({
      approved: t.approved + events.filter((e) => e.kind === 'authorization' && e.approved).length,
      declined: t.declined + events.filter((e) => e.kind === 'authorization' && !e.approved).length,
      duplicates: t.duplicates + events.filter((e) => e.kind === 'duplicate').length,
    }))
    onAnyEventRef.current()
  }, [])

  useEffect(() => {
    const timer = window.setInterval(flush, 120)
    return () => window.clearInterval(timer)
  }, [flush])

  return { receipts, decisions, totals, connected }
}
