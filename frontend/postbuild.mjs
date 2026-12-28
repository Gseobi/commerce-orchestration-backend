// GitHub-hosted Linux runners already provide Google Chrome.
if (process.env.GITHUB_ACTIONS === 'true') await import('./browser-check.mjs')
