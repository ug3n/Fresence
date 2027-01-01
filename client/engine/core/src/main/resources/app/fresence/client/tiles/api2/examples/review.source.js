source({ needs: {
  queue: {
    shell: "gh search prs --review-requested=@me --state=open --limit 100 --json number --jq length",
    of: "any",
    every: "5m",
    read: answer => ({ count: Number(answer) }),
  },
} });
