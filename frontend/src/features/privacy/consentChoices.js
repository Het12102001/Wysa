export const optionalConsents = [
  {
    type: 'AI_PROCESSING',
    title: 'AI processing',
    description: 'Allow Groq to process messages you send and a limited history from the same conversation.',
    disabled: 'AI chat, conversation analysis, and AI reports stay unavailable.',
  },
  {
    type: 'CONVERSATION_ANALYSIS',
    title: 'Conversation analysis',
    description: 'Allow Groq to analyze a limited selection of your messages when you request a reflection insight.',
    disabled: 'Conversation insights and AI reports stay unavailable.',
  },
  {
    type: 'REPORT_GENERATION',
    title: 'Report generation',
    description: 'Allow personalized weekly and monthly reflections using eligible conversation insights when AI processing and conversation analysis are enabled.',
    disabled: 'AI-generated reports stay unavailable.',
  },
]
