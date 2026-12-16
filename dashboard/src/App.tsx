import Dashboard from './Dashboard'
import PayTerminal from './PayTerminal'

/** Two pages: the dashboard, and the phone terminal at /pay (opened from the QR code). */
export default function App() {
  return window.location.pathname.startsWith('/pay') ? <PayTerminal /> : <Dashboard />
}
