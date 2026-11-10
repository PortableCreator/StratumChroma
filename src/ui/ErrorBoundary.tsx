import { Component, type ReactNode } from 'react'
import { Button } from './primitives'

/** A render error unmounts the whole tree; this shows a way out instead of a white window (#91). */
export class ErrorBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false }

  static getDerivedStateFromError() {
    return { failed: true }
  }

  componentDidCatch() {
    // The "Save changes?" dialog went with the tree, so a held close could never be answered.
    window.stratumchroma.rendererFailed()
  }

  render() {
    if (!this.state.failed) return this.props.children
    return (
      <div className="sp-empty" role="alert">
        <div>Something went wrong showing this project.</div>
        <div className="sp-meta">Reload to carry on. Changes since your last save are lost.</div>
        <Button onClick={() => window.location.reload()}>Reload</Button>
      </div>
    )
  }
}
