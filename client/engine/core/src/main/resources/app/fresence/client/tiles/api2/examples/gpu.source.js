source({ needs: {
  gpu: {
    shell: "nvidia-smi --query-gpu=utilization.gpu,temperature.gpu --format=csv,noheader,nounits",
    every: "10s",
    read: answer => { const [load, temp] = String(answer).split(",").map(Number); return { load, temp }; },
  },
} });
