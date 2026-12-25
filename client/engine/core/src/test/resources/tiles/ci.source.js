source({
  every: "30s",
  shell: "gh run list -L1 --json status,conclusion,startedAt",
});
