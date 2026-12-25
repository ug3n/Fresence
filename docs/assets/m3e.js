// Zensical draws diagrams into a closed shadow root, so only themeCSS reaches their shapes.
(() => {
  if (!window.mermaid) return;

  const themeCSS = `
    .node rect{rx:18px;ry:18px;stroke-width:0}
    .node circle,.node ellipse,.node polygon,.node path{stroke-width:0}
    .cluster rect{rx:28px;ry:28px;fill:var(--m3-group)!important;stroke:none!important}
    .edgePath path,.flowchart-link{stroke-width:2.25px;stroke-linecap:round}
    rect.actor{rx:20px;ry:20px;stroke-width:0!important}
    rect.note{rx:14px;ry:14px}
    .messageLine0,.messageLine1{stroke-width:2px;stroke-linecap:round}
    .nodeLabel,.cluster-label,text.actor,.messageText,.noteText{font-family:"Google Sans Flex",sans-serif!important}
    .nodeLabel{font-weight:550}
    .edgeLabel,.edgeLabel .label,.edgeLabel .label div{background:transparent!important}
    .edgeLabel rect{fill:none!important;stroke:none!important}
    .edgeLabel p{background:var(--m3-secondary)!important;color:var(--m3-on-secondary)!important;border-radius:99px;box-shadow:0 0 0 4px var(--m3-secondary);padding:0 6px;font:600 13px "Google Sans Flex",sans-serif}
    .marker path,marker[id$="arrowhead"] path{fill:none!important;stroke:var(--md-mermaid-edge-color)!important;stroke-width:1.8px!important;stroke-linecap:round;stroke-linejoin:round}
    marker[id*="pointEnd"] path,marker[id$="arrowhead"] path{d:path("M 2 1.5 L 8.5 5 L 2 8.5")}
    marker[id*="pointStart"] path{d:path("M 8 1.5 L 1.5 5 L 8 8.5")}
  `;

  const initialize = window.mermaid.initialize.bind(window.mermaid);
  window.mermaid.initialize = (config) =>
    initialize({
      ...config,
      themeCSS: (config.themeCSS || "") + themeCSS,
      flowchart: { curve: "basis", padding: 18, nodeSpacing: 40, rankSpacing: 55 },
    });
})();
