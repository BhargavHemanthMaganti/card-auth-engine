import { useCallback, useEffect, useRef, useState } from 'react'
import { CardPanel } from './components/CardPanel'
import { ProofPanel } from './components/ProofPanel'
import { ReceiptTape } from './components/ReceiptTape'
import { api, type Card, type CompanySummary } from './lib/api'
import { useLiveFeed } from './lib/useLiveFeed'

export default function App() {
  const [companies, setCompanies] = useState<CompanySummary[]>([])
  const [companyId, setCompanyId] = useState<string | null>(null)
  const [cards, setCards] = useState<Card[]>([])
  const [cardId, setCardId] = useState<string | null>(null)
  const [loadError, setLoadError] = useState(false)
  const companyRef = useRef(companyId)
  companyRef.current = companyId

  const loadCompanies = useCallback(async () => {
    try {
      const list = await api.companies()
      setCompanies(list)
      setLoadError(false)
      setCompanyId((current) => current ?? list[0]?.id ?? null)
    } catch {
      setLoadError(true)
    }
  }, [])

  const loadCards = useCallback(async (id: string | null) => {
    if (!id) return
    const list = await api.cards(id).catch(() => null)
    if (!list || companyRef.current !== id) return
    setCards(list)
    setCardId((current) => (current && list.some((c) => c.id === current) ? current : list[0]?.id ?? null))
  }, [])

  // Balances change with every event; refresh at most a few times a second
  const pending = useRef<number | null>(null)
  const refresh = useCallback(() => {
    if (pending.current !== null) return
    pending.current = window.setTimeout(() => {
      pending.current = null
      loadCompanies()
      loadCards(companyRef.current)
    }, 300)
  }, [loadCompanies, loadCards])

  const { receipts, decisions, totals, connected } = useLiveFeed(refresh)

  useEffect(() => {
    loadCompanies()
  }, [loadCompanies])

  useEffect(() => {
    setCards([])
    setCardId(null)
    loadCards(companyId)
  }, [companyId, loadCards])

  return (
    <div className="mx-auto max-w-[1440px] px-4 pb-12 sm:px-6 lg:px-8">
      <Header connected={connected} />
      {loadError && (
        <p role="alert" className="mb-6 rounded-md bg-paper px-4 py-3 text-sm text-decline">
          Can't reach the API. Start it with <code className="font-receipt">make run</code> and this page reconnects on
          its own.
        </p>
      )}
      <main className="grid grid-cols-[minmax(0,1fr)] gap-10 lg:grid-cols-[minmax(300px,360px)_minmax(0,1fr)_minmax(280px,340px)] lg:gap-8">
        <CardPanel
          companies={companies}
          companyId={companyId}
          onCompany={setCompanyId}
          cards={cards}
          cardId={cardId}
          onCard={setCardId}
          refresh={refresh}
        />
        <ReceiptTape receipts={receipts} connected={connected} />
        <ProofPanel decisions={decisions} totals={totals} refresh={refresh} />
      </main>
    </div>
  )
}

function Header({ connected }: { connected: boolean }) {
  const [auto, setAuto] = useState<boolean | null>(null)

  useEffect(() => {
    api.autoTraffic().then((r) => setAuto(r.enabled)).catch(() => {})
  }, [])

  async function toggle() {
    const r = await api.setAutoTraffic(!auto)
    setAuto(r.enabled)
  }

  return (
    <header className="flex flex-col gap-4 py-6 sm:flex-row sm:items-end sm:justify-between">
      <div>
        <h1 className="text-[1.75rem] leading-tight font-extrabold tracking-tight">Card authorization engine</h1>
        <p className="mt-1 max-w-[62ch] text-ink-soft">
          Swipe a company card and the engine approves or declines it in milliseconds, holds the money, and charges the
          final amount later. Everything below is live.
        </p>
      </div>
      <div className="flex items-center gap-5 text-sm">
        <span className="flex items-center gap-2" role="status">
          <span
            className={`size-2.5 rounded-full ${connected ? 'bg-approve' : 'bg-decline'}`}
            aria-hidden
          />
          {connected ? 'Connected' : 'Reconnecting'}
        </span>
        {auto !== null && (
          <label className="flex cursor-pointer items-center gap-2">
            <button
              role="switch"
              aria-checked={auto}
              onClick={toggle}
              className={`relative h-6 w-11 rounded-full transition-colors ${auto ? 'bg-cobalt' : 'bg-rule'}`}
            >
              <span
                className={`absolute top-0.5 left-0.5 size-5 rounded-full bg-white shadow transition-transform ${
                  auto ? 'translate-x-5' : ''
                }`}
              />
            </button>
            Background swipes
          </label>
        )}
      </div>
    </header>
  )
}
