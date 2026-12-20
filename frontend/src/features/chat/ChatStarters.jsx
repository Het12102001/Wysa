import { ArrowUpRight, HeartHandshake, Sparkles, Sun, Waves } from 'lucide-react'

const starters = [
  ['I want to reflect on my day.', Sun, 'gold'],
  ['I’ve been feeling stressed lately.', Waves, 'green'],
  ['Help me understand how I’m feeling.', HeartHandshake, 'rose'],
  ['Something good happened today.', Sparkles, 'violet'],
]

export default function ChatStarters({ onChoose, disabled }) {
  return (
    <ul className="chat-starters" aria-label="Conversation starters">
      {starters.map(([prompt, Icon, tone]) => (
        <li key={prompt}>
          <button type="button" className="chat-starter" disabled={disabled} onClick={() => onChoose(prompt)}>
            <span className={'chat-starter-icon ' + tone}><Icon size={18} strokeWidth={1.75} aria-hidden="true" /></span>
            <span>{prompt}</span><ArrowUpRight size={15} className="chat-starter-arrow" aria-hidden="true" />
          </button>
        </li>
      ))}
    </ul>
  )
}
