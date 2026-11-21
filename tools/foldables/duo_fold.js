// Folds or unfolds the iPhone Duo simulator through Xcode 27's DeviceHub (it replaced Simulator.app).
// DeviceHub has no command line for the hinge; its Duo window has Closed / Partially Open / Open
// buttons, which this presses through the accessibility API.
//   open -a /Applications/Xcode.app/Contents/Applications/DeviceHub.app   (pick the Duo in its sidebar)
//   osascript -l JavaScript tools/foldables/duo_fold.js Open|Closed|"Partially Open"
// The terminal running it needs Accessibility permission (System Settings › Privacy & Security).
function run(argv) {
  const want = argv[0] || 'Open';
  const p = Application('System Events').processes.byName('DeviceHub');
  const w = p.windows().find(x => x.name().startsWith('iPhone Duo'));
  if (!w) return 'No iPhone Duo window in DeviceHub: select the Duo in its sidebar first';
  const b = w.entireContents().find(e => { try { return e.role() === 'AXButton' && e.help() === want } catch (_) { return false } });
  if (!b) return `No "${want}" button (use Open, Closed or "Partially Open")`;
  b.click();
  return 'clicked ' + want;
}
