# Owner checklist: Clojars for earth.exponential/exponentialcms-client-clojure

The release workflow (`.github/workflows/release.yml`) already turns every tag `v<version>` into a GitHub release with
the jar, its pom and `SHA256SUMS` attached. Clojars has no trusted publishing: the job `Clojars` deploys with a deploy
token in the repository secrets `CLOJARS_USERNAME` and `CLOJARS_DEPLOY_TOKEN`, and skips itself while they are not
set. It never deploys a version that is on Clojars already.

The coordinates are `earth.exponential/exponentialcms-client-clojure`: the group is the one the Kotlin client uses on
Maven Central, and the artifact carries `-clojure` because `earth.exponential:exponentialcms-client` on Maven Central
is the Kotlin client (Clojars refuses a name that is on Maven Central, and a deps.edn would resolve it from Maven
Central first). The name was free on Clojars and Maven Central on 2026-12-16.

**State (2026-12-16): waiting for the owner.** 0.0.1 is a GitHub release; Clojars is skipped until the token is set.

## 1. The account (clojars.org)

1. Sign up at <https://clojars.org/register> (or log in with GitHub) with the address that is to own the library, and
   switch on two-factor authentication (Profile, Two-Factor Authentication).

## 2. The group earth.exponential (verified once)

Clojars takes new libraries only in a verified reverse-domain group. `earth.exponential` is verified with a DNS record
of `exponential.earth`:

1. A TXT record on `exponential.earth` (the domain itself, not a subdomain) with the content
   `clojars <your clojars username>`, for example `clojars se7enxweb`. It can stay next to other TXT records.
2. When it resolves (`dig +short TXT exponential.earth`), open <https://clojars.org/verify/group>, choose the DNS
   method, enter the group `earth.exponential` and the domain `exponential.earth`, and verify.
3. The TXT record can be removed after the verification; the group stays verified. Subgroups
   (`earth.exponential.*`) are verified from it without another record.

(Without the domain: `io.github.se7enxweb` is verified automatically for the account that logs in with GitHub as
se7enxweb. That would change the coordinates, `build.clj` and the release workflow; earth.exponential is preferred so
the JVM clients share one group.)

## 3. The deploy token

Profile, **Deploy Tokens**, create one: name `exponentialcms-client-clojure release`, scope
`earth.exponential/exponentialcms-client-clojure` (or the group `earth.exponential`), single use off. Copy the token
once; Clojars does not show it again. Keep a copy root-only on the servers, as the other registry keys are kept:

```sh
install -d -m 0700 /root/.config/clojars
install -m 0600 /dev/stdin /root/.config/clojars/exponentialcms-deploy.token   # paste the token, then Ctrl-D
```

## 4. The repository secrets

```sh
printf '%s' '<your clojars username>' | gh secret set CLOJARS_USERNAME -R se7enxweb/exponentialcms-client-clojure
gh secret set CLOJARS_DEPLOY_TOKEN -R se7enxweb/exponentialcms-client-clojure < /root/.config/clojars/exponentialcms-deploy.token
```

## 5. Deploy the versions released before

Actions, **Release**, **Run workflow**, tag `v0.0.1` (and every later tag released before step 4), or
`gh workflow run release.yml -R se7enxweb/exponentialcms-client-clojure -f tag=v0.0.1`. The GitHub job sees the
release exists and leaves it unchanged; the Clojars job runs `clojure -T:build deploy`:
<https://clojars.org/earth.exponential/exponentialcms-client-clojure>. Every later tag is deployed by itself.

## Afterwards

- More members of the group (Clojars, the group page), so the library does not depend on one account.
- A token that leaked: disable it on Clojars (Deploy Tokens), create a new one and repeat step 4.
