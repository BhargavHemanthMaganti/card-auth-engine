// Talks to the Java API. All amounts are integer cents (`*_minor`), JSON is snake_case.
// In development Vite proxies these paths to :8080. In production set VITE_API_URL.
export const API_URL: string = import.meta.env.VITE_API_URL ?? ''

export type DeclineReason =
  | 'card_frozen'
  | 'card_closed'
  | 'currency_not_supported'
  | 'merchant_category_blocked'
  | 'over_transaction_limit'
  | 'over_monthly_limit'
  | 'insufficient_funds'

export type AuthStatus = 'approved' | 'declined' | 'partially_captured' | 'captured' | 'reversed' | 'expired'
export type CardStatus = 'active' | 'frozen' | 'closed'

export interface CompanySummary {
  id: string
  name: string
  available_minor: number
  held_minor: number
  currency: string
}

export interface CardControls {
  per_txn_limit_minor?: number
  monthly_limit_minor?: number
  allowed_mccs?: string[]
  blocked_mccs?: string[]
}

export interface Card {
  id: string
  company_id: string
  cardholder_name: string
  last4: string
  status: CardStatus
  controls: CardControls
  spent_this_month_minor: number
}

export interface RuleCheck {
  rule: string
  passed: boolean
  detail?: string
}

export interface AuthorizationView {
  id: string
  network_auth_id: string
  card_id: string
  card_last4: string
  cardholder_name: string
  company_id: string
  amount_minor: number
  currency: string
  merchant_name: string
  mcc: string
  approved: boolean
  status: AuthStatus
  decline_reason?: DeclineReason
  held_minor: number
  captured_minor: number
  refunded_minor: number
  rules_evaluated: RuleCheck[]
  decision_ms?: number
  available_after_minor?: number
  created_at: string
}

/** Pushed over /events for every decision and every change after it. */
export interface SwipeEvent {
  kind: 'authorization' | 'duplicate' | 'capture' | 'reversal' | 'refund' | 'expiry'
  authorization_id: string
  network_id: string
  card_id: string
  card_last4?: string
  cardholder_name?: string
  company_id?: string
  merchant_name: string
  mcc: string
  amount_minor: number
  currency: string
  approved?: boolean
  decline_reason?: DeclineReason
  status?: AuthStatus
  decision_ms?: number
  available_after_minor?: number
  at: string
}

export interface AuthorizationResponse {
  authorization_id: string
  approved: boolean
  decline_reason?: DeclineReason
  available_after_minor: number
  decision_ms: number
}

export interface DoubleSwipeResult {
  first: AuthorizationResponse
  second: AuthorizationResponse
  same_answer: boolean
  authorizations_created: number
}

export interface LedgerHealth {
  balanced: boolean
  no_overdrafts: boolean
  cached_balances_match: boolean
  transactions: number
  healthy: boolean
}

export interface StressResult {
  sent: number
  approved: number
  declined: number
  errors: number
  duplicates_sent: number
  duplicates_all_got_same_answer: boolean
  unique_swipes: number
  authorizations_created: number
  decline_reasons: Record<string, number>
  p50_ms: number
  p99_ms: number
  max_ms: number
  elapsed_ms: number
  swipes_per_second: number
  ledger: LedgerHealth
}

export class ApiError extends Error {
  constructor(message: string, readonly status: number) {
    super(message)
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(API_URL + path, {
    ...init,
    headers: { 'Content-Type': 'application/json', ...(init?.headers ?? {}) },
  })
  if (!res.ok) {
    let message = `Request failed (${res.status})`
    try {
      const body = await res.json()
      message = body?.error?.message ?? message
    } catch {
      // not JSON; keep the generic message
    }
    throw new ApiError(message, res.status)
  }
  return res.json() as Promise<T>
}

const post = <T>(path: string, body?: unknown, headers?: Record<string, string>) =>
  request<T>(path, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body), headers })

export const api = {
  companies: () => request<CompanySummary[]>('/companies'),
  cards: (companyId: string) => request<Card[]>(`/companies/${companyId}/cards`),
  recent: (limit = 40) => request<AuthorizationView[]>(`/authorizations?limit=${limit}`),
  authorization: (id: string) => request<AuthorizationView>(`/authorizations/${id}`),
  topUp: (companyId: string, cents: number) =>
    post(`/companies/${companyId}/fund`, { amount_minor: cents }, { 'Idempotency-Key': crypto.randomUUID() }),
  setCardStatus: (cardId: string, status: CardStatus) =>
    request<Card>(`/cards/${cardId}`, { method: 'PATCH', body: JSON.stringify({ status }) }),
  swipe: (cardId: string) => post('/simulator/swipes', { card_id: cardId }),
  doubleSwipe: (cardId: string) => post<DoubleSwipeResult>('/simulator/double-swipes', { card_id: cardId }),
  stress: (count: number) => post<StressResult>('/simulator/stress', { count, concurrency: 16 }),
  autoTraffic: () => request<{ enabled: boolean }>('/simulator/auto'),
  setAutoTraffic: (enabled: boolean) =>
    request<{ enabled: boolean }>('/simulator/auto', { method: 'PUT', body: JSON.stringify({ enabled }) }),
}

const EVENT_KINDS: SwipeEvent['kind'][] = ['authorization', 'duplicate', 'capture', 'reversal', 'refund', 'expiry']

/** Opens the live stream. The browser reconnects on its own if the connection drops. */
export function subscribe(onEvent: (e: SwipeEvent) => void, onConnection: (connected: boolean) => void) {
  const source = new EventSource(API_URL + '/events')
  source.onopen = () => onConnection(true)
  source.onerror = () => onConnection(false)
  for (const kind of EVENT_KINDS) {
    source.addEventListener(kind, (msg) => onEvent(JSON.parse((msg as MessageEvent).data)))
  }
  return () => source.close()
}
