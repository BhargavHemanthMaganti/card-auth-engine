import { useCallback, useEffect, useRef, useState } from 'react'
import {
  api,
  subscribe,
  type AuthStatus,
  type AuthorizationView,
  type DecidedBy,
  type DeclineReason,
  type EngineStatus,
  type LiveMessage,
  type Reconciliation,
  type SwipeEvent,
} from './api'
import { money } from './format'

/** One printed receipt on the tape. */
export interface Receipt {
  /** The authorization id, or the network's id while a stand-in decision waits to sync. */
  id: string
  networkId: string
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
  decidedBy: DecidedBy
  /** Stand-in decision the engine hasn't caught up on yet. */
  waitingToSync: boolean
  engineWouldApprove?: boolean
  engineDeclineReason?: DeclineReason
  /** Money the bank fronted because the company was short. */
  uncovered: number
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

export interface Totals {
  approved: number
  declined: number
  duplicates: number
  standIn: number
  phone: number
  reasons: Partial<Record<DeclineReason, number>>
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
    networkId: v.network_auth_id,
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
    decidedBy: v.decided_by ?? 'issuer',
    waitingToSync: false,
    engineWouldApprove: v.engine_would_approve,
    engineDeclineReason: v.engine_decline_reason,
    uncovered: v.uncovered_minor ?? 0,
    afterwards,
    duplicates: 0,
    fresh: false,
  }
}

function fromEvent(e: SwipeEvent, fresh: boolean): Receipt {
  const standIn = e.kind === 'stand_in'
  return {
    id: e.authorization_id ?? e.network_id,
    networkId: e.network_id,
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
    decidedBy: e.decided_by ?? 'issuer',
    waitingToSync: standIn,
    engineWouldApprove: e.engine_would_approve,
    engineDeclineReason: e.engine_decline_reason,
    uncovered: e.uncovered_minor ?? 0,
    afterwards: [],
    duplicates: 0,
    fresh,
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

function applySwipe(list: Receipt[], e: SwipeEvent, animate: boolean): Receipt[] {
  switch (e.kind) {
    case 'authorization':
    case 'stand_in': {
      const id = e.authorization_id ?? e.network_id
      if (list.some((r) => r.id === id)) return list
      return [fromEvent(e, animate), ...list]
    }
    case 'advice': {
      // The engine caught up on a stand-in decision: re-key the receipt by its new authorization id
      const index = list.findIndex((r) => r.networkId === e.network_id)
      const synced: Partial<Receipt> = {
        id: e.authorization_id!,
        waitingToSync: false,
        engineWouldApprove: e.engine_would_approve,
        engineDeclineReason: e.engine_decline_reason,
        uncovered: e.uncovered_minor ?? 0,
        status: e.status ?? (e.approved ? 'approved' : 'declined'),
      }
      if (index === -1) return [{ ...fromEvent(e, animate), ...synced }, ...list]
      const next = [...list]
      next[index] = { ...next[index], ...synced }
      return next
    }
    case 'duplicate':
      return list.map((r) => (r.id === e.authorization_id ? { ...r, duplicates: r.duplicates + 1 } : r))
    default:
      return list.map((r) =>
        r.id === e.authorization_id
          ? { ...r, status: e.status ?? r.status, afterwards: [...r.afterwards, afterwardsLine(e, r)] }
          : r,
      )
  }
}

interface Handlers {
  /** Every batch of live messages, for the money map and sound. */
  onBatch?: (messages: LiveMessage[]) => void
  onEngine?: (status: EngineStatus) => void
  onReconciliation?: (report: Reconciliation) => void
  /** Something changed: balances should be re-read. */
  refresh?: () => void
}

/**
 * Keeps the receipt tape in sync with the server: loads recent swipes, then applies
 * live events. Events are batched every 120 ms so a 1,000-swipe stress test doesn't
 * re-render the page 1,000 times.
 */
export function useLiveFeed(handlers: Handlers) {
  const [receipts, setReceipts] = useState<Receipt[]>([])
  const [decisions, setDecisions] = useState<Decision[]>([])
  const [totals, setTotals] = useState<Totals>({ approved: 0, declined: 0, duplicates: 0, standIn: 0, phone: 0, reasons: {} })
  const [connected, setConnected] = useState(false)
  const queue = useRef<LiveMessage[]>([])
  const handlersRef = useRef(handlers)
  handlersRef.current = handlers

  useEffect(() => {
    api.recent(40).then((views) => setReceipts(views.map(fromView))).catch(() => {})
    return subscribe((m) => {
      // Status changes are rare and urgent: hand them over straight away
      if (m.type === 'engine') handlersRef.current.onEngine?.(m.event)
      else if (m.type === 'reconciliation') handlersRef.current.onReconciliation?.(m.event)
      queue.current.push(m)
    }, setConnected)
  }, [])

  const flush = useCallback(() => {
    const messages = queue.current
    if (messages.length === 0) return
    queue.current = []
    const swipes = messages.flatMap((m) => (m.type === 'swipe' ? [m.event] : []))
    const animate = swipes.length <= 6 // a burst prints instantly instead of animating each one

    if (swipes.length) {
      setReceipts((current) => {
        let next = current.map((r) => (r.fresh ? { ...r, fresh: false } : r))
        for (const e of swipes) next = applySwipe(next, e, animate)
        return next.slice(0, MAX_RECEIPTS)
      })
      const decided = swipes.filter((e) => e.kind === 'authorization' || e.kind === 'stand_in')
      const timed = decided.filter((e) => e.kind === 'authorization' && e.decision_ms !== undefined)
      if (timed.length) {
        setDecisions((d) => [...d, ...timed.map((e) => ({ ms: Number(e.decision_ms), approved: Boolean(e.approved) }))].slice(-MAX_DECISIONS))
      }
      setTotals((t) => {
        const reasons = { ...t.reasons }
        for (const e of decided) {
          if (!e.approved && e.decline_reason) reasons[e.decline_reason] = (reasons[e.decline_reason] ?? 0) + 1
        }
        return {
          approved: t.approved + decided.filter((e) => e.approved).length,
          declined: t.declined + decided.filter((e) => !e.approved).length,
          duplicates: t.duplicates + swipes.filter((e) => e.kind === 'duplicate').length,
          standIn: t.standIn + decided.filter((e) => e.kind === 'stand_in').length,
          phone: t.phone + decided.filter((e) => e.network_id.startsWith('tap_')).length,
          reasons,
        }
      })
    }
    handlersRef.current.onBatch?.(messages)
    handlersRef.current.refresh?.()
  }, [])

  useEffect(() => {
    const timer = window.setInterval(flush, 120)
    return () => window.clearInterval(timer)
  }, [flush])

  return { receipts, decisions, totals, connected }
}
