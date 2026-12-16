import QRCode from 'qrcode'
import { useEffect, useState } from 'react'
import { api } from '../lib/api'

/**
 * Shows a QR code that opens the tap-to-pay page on a phone. Locally, it points at this
 * computer's address on the Wi-Fi (localhost would mean the phone itself).
 */
export function PhonePanel({ phonePayments }: { phonePayments: number }) {
  const [addresses, setAddresses] = useState<string[] | null>(null)
  const [pick, setPick] = useState(0)
  const [svg, setSvg] = useState('')

  const { hostname, port, protocol, origin } = window.location
  const isLocalhost = hostname === 'localhost' || hostname === '127.0.0.1'

  useEffect(() => {
    if (!isLocalhost) return
    api.terminalAddress().then((r) => setAddresses(r.addresses)).catch(() => setAddresses([]))
  }, [isLocalhost])

  const url = isLocalhost
    ? addresses && addresses.length > 0
      ? `${protocol}//${addresses[pick % addresses.length]}${port ? `:${port}` : ''}/pay`
      : null
    : `${origin}/pay`

  useEffect(() => {
    if (!url) return
    QRCode.toString(url, { type: 'svg', margin: 0, errorCorrectionLevel: 'M', color: { dark: '#1b2230', light: '#fbfbf8' } })
      .then(setSvg)
      .catch(() => setSvg(''))
  }, [url])

  return (
    <div>
      <h2 className="text-lg font-semibold">Pay from your phone</h2>
      <p className="mt-1 text-sm text-ink-soft">
        Scan with your camera, pick a card and a shop, tap Pay. Your receipt prints here.
      </p>
      <div className="mt-4 flex items-start gap-4">
        <div className="w-36 shrink-0 bg-paper p-3 shadow-[0_1px_0_var(--color-rule)]">
          {url && svg ? (
            <div className="aspect-square" role="img" aria-label={`QR code for ${url}`} dangerouslySetInnerHTML={{ __html: svg }} />
          ) : (
            <div className="grid aspect-square place-items-center text-center text-xs text-ink-soft">
              {addresses === null ? 'Loading…' : 'No Wi-Fi address found'}
            </div>
          )}
        </div>
        <div className="min-w-0 space-y-2 text-sm">
          {url && (
            <a href={url} target="_blank" rel="noreferrer" className="block truncate font-receipt text-xs text-cobalt underline">
              {url.replace(/^https?:\/\//, '')}
            </a>
          )}
          {isLocalhost && <p className="text-ink-soft">Your phone must be on the same Wi-Fi as this computer.</p>}
          {isLocalhost && addresses && addresses.length > 1 && (
            <button onClick={() => setPick((p) => p + 1)} className="text-left text-cobalt underline">
              Not opening? Try another address
            </button>
          )}
          <p className="tabular-nums">
            {phonePayments === 0 ? 'No phone payments yet.' : `${phonePayments} phone ${phonePayments === 1 ? 'payment' : 'payments'} so far.`}
          </p>
        </div>
      </div>
    </div>
  )
}
