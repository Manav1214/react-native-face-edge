# Publishing to GitHub and npm

Replace `YOUR_NAME` with your GitHub username. Run commands in the project folder.

## Before the first publish

- [ ] If this was built for your employer, get written permission to publish it.
- [ ] Never commit worker photos, exported `.fedge` files or company code.
- [ ] Test the demo app on real phones.

## 1. Create the GitHub repository

1. Sign in at https://github.com and open https://github.com/new
2. Repository name: `react-native-face-edge`. Choose **Public**.
3. Leave README, .gitignore and licence **unticked**; the project already has them.
4. Click **Create repository**.

## 2. Put your details in `package.json`

- `repository.url`: `git+https://github.com/YOUR_NAME/react-native-face-edge.git`
- `bugs.url`: `https://github.com/YOUR_NAME/react-native-face-edge/issues`
- `homepage`: `https://github.com/YOUR_NAME/react-native-face-edge#readme`
- `author`: your name. An email is optional and will be public.
- `version`: already `0.1.0-beta.0`

Also put your name in `LICENSE`, and the real contact in `CODE_OF_CONDUCT.md`.

## 3. Push the code

```sh
git init -b main
git add .
git update-index --chmod=+x example/android/gradlew
git status          # check that nothing private is listed
git commit -m "Initial beta"
git remote add origin https://github.com/YOUR_NAME/react-native-face-edge.git
git push -u origin main
```

A browser window asks you to sign in the first time. Commits show your git email publicly; to hide it, use the `noreply` address from GitHub > Settings > Emails:

```sh
git config user.email "YOUR_NOREPLY_ADDRESS"
```

Then open the **Actions** tab on GitHub and wait for the checks to turn green.

## 4. Create an npm account

1. Sign up at https://www.npmjs.com/signup and confirm your email.
2. Turn on two-factor authentication under Account > Security.
3. Run `npm login`, then `npm whoami` to check it worked.

## 5. Check the package

```sh
corepack yarn tsc
corepack yarn lint
corepack yarn test
npm publish --tag beta --dry-run
```

The list must contain `lib`, `src`, `android` and five `.onnx` files, and no photos or test fixtures.

## 6. Publish the beta

```sh
npm publish --tag beta
```

People install it with `npm install react-native-face-edge@beta`. A published version can never be changed or reused, so raise the version for every release.

## 7. Tag the release

```sh
git tag v0.1.0-beta.0
git push origin v0.1.0-beta.0
```

On GitHub: **Releases > Draft a new release**, pick the tag, write what changed, tick **pre-release** and publish.

## Later releases

1. Change `version` in `package.json`: fixes `0.1.1`, new features `0.2.0`, first stable `1.0.0`.
2. Commit, push and wait for green checks.
3. `npm publish --tag beta` for betas, or `npm publish` for stable versions.
4. Tag and create the GitHub release.
