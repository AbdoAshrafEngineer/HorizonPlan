# Releasing to Google Play (closed testing)

## 1. Create your upload key (once, on your own PC)

You create and keep this key. Never send it to anyone or put it in the repo.

```bash
keytool -genkeypair -v -keystore horizon-upload.jks -alias upload \
  -keyalg RSA -keysize 4096 -validity 10000
```

Back up `horizon-upload.jks` and both passwords somewhere safe (a password manager).

## 2. Add the four GitHub secrets (from the same PC)

```bash
gh secret set HORIZON_KEYSTORE_BASE64 -R AbdoAshrafEngineer/HorizonPlan < <(base64 -w0 horizon-upload.jks)
gh secret set HORIZON_KEYSTORE_PASSWORD -R AbdoAshrafEngineer/HorizonPlan
gh secret set HORIZON_KEY_ALIAS -R AbdoAshrafEngineer/HorizonPlan --body upload
gh secret set HORIZON_KEY_PASSWORD -R AbdoAshrafEngineer/HorizonPlan
```

(`gh secret set` without `--body` asks you to type the value, so it never lands in your shell history.)

## 3. Build the bundle

GitHub → Actions → **Play bundle** → Run workflow → enter the version (e.g. `1.0.0`).
Download the `.aab` artifact when it finishes. Each run gets a higher version code automatically.

## Before you switch your own phone to the Play version

The test APK from GitHub and the Play version are signed with different keys, so Android will not update one
with the other. You have to uninstall the test APK first, and that deletes its tasks and history.

## 4. Play Console

1. Create the app: name **HorizonPlan: Week Planner**, default language English, Free.
2. Turn on **Play App Signing** (default) and upload the `.aab` to **Testing → Closed testing**.
3. Store listing: text in `store/listing/en-US` and `store/listing/ar`, icon `store/graphics/icon-512.png`,
   feature graphic `store/graphics/feature-1024x500.png`, plus 2–8 phone screenshots.
4. Turn on GitHub Pages once: repo Settings → Pages → Deploy from branch → `main` / `/docs`.
   Privacy policy URL: https://abdoashrafengineer.github.io/HorizonPlan/privacy.html
5. **Data safety**: "No data collected" and "No data shared". The app sends nothing; speech is
   handled by the phone's own speech service.
6. If Play asks about usage access (`PACKAGE_USAGE_STATS`): explain it shows the user's
   own phone time in Insights, on the device only. The app shows its own explanation with an "Agree" button
   right before the system page (Settings → Phone time); record that screen if a video is requested.
7. Content rating questionnaire (productivity app, no user content) and target audience 13+.
8. Testers: personal developer accounts need **12+ testers opted in for 14 days** before production.
   Add the WhatsApp group's Gmail addresses as a tester list and share the opt-in link there.
