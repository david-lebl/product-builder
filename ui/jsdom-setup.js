// Preloaded (`node --require`) by the Scala.js UI tests' jsdom environment (see `UiJsTests` in build.mill).
// The environment creates its DOM with `resources: "usable"` (it loads the test bundle itself as a `file:` script), so
// jsdom would also fetch every http(s) `<img>` / `<iframe>` source the views render (demo images, fake blob links),
// and a failed fetch aborts the run. Tests are hermetic: network resources are never fetched.
const path = require('path');
const { ResourceLoader } = require(path.join(process.env.NODE_PATH, 'jsdom'));
const fetchResource = ResourceLoader.prototype.fetch;
ResourceLoader.prototype.fetch = function (url, options) {
  return /^https?:/i.test(url) ? null : fetchResource.call(this, url, options);
};
