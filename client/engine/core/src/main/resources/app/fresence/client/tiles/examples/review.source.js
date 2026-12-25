source({
  every: "5m",
  shell: "gh search prs --review-requested=@me --state=open --limit 100 --json number --jq length",
});
