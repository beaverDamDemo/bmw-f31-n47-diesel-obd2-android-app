/*
 * Google Cloud IDs for "Open from Google Drive". All three are public by design (they end up in
 * every visitor's browser anyway); protect them in the Cloud console instead:
 *   - clientId: OAuth client of type "Web application", authorised JavaScript origin
 *               https://beaverdamdemo.github.io
 *   - apiKey:   API key restricted to the Google Picker API and to the website
 *               (HTTP referrer https://beaverdamdemo.github.io/*)
 *   - appId:    the Cloud project NUMBER (Cloud console → project settings), not the project id
 * While any of them is empty the Drive button stays hidden. See README → "Google Drive backup".
 */
window.DRIVE_CONFIG = {
  clientId: "711123948487-13e693hckjck0op0fiekrd743l60o3hp.apps.googleusercontent.com",
  apiKey: "AIzaSyDpXGIhi5gOfVOrERUVZZLp5wptox8ekkg",
  appId: "711123948487",
};
