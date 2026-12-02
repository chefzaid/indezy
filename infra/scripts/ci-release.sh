#!/usr/bin/env bash
set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$repository_root"

phase="${1:-all}"

publish_release() {
  : "${APP_VERSION:?APP_VERSION is required}"
  infra/scripts/check-onboarding-revision.sh publish
  infra/scripts/ci-container-build.sh publish

  output_dir="$repository_root/package-output"
  package_url="$PACKAGE_REGISTRY_API_V4_URL/projects/$CI_PROJECT_ID/packages/generic/$CI_PROJECT_NAME/$APP_VERSION"
  mkdir -p "$output_dir"
  cp indezy-server/target/indezy-server.jar "$output_dir/indezy-server-$APP_VERSION.jar"
  cp "indezy-web/indezy-web-$APP_VERSION.tar.gz" "$output_dir/"
  (cd "$output_dir" && sha256sum ./* > SHA256SUMS)
  for artifact in "$output_dir"/*; do
    artifact_name="$(basename "$artifact")"
    curl --fail --show-error --silent --retry 3 --header "JOB-TOKEN: $CI_JOB_TOKEN" \
      --upload-file "$artifact" "$package_url/$artifact_name"
  done

  git fetch origin "$CI_DEFAULT_BRANCH"
  test "$CI_COMMIT_SHA" = "$(git rev-parse "origin/$CI_DEFAULT_BRANCH")"
  git checkout -B "$CI_DEFAULT_BRANCH" "origin/$CI_DEFAULT_BRANCH"
  infra/scripts/set-project-version.sh "$APP_VERSION"
  infra/scripts/set-image-tags.sh "$APP_VERSION"
  git config user.name "Indezy GitLab CI"
  git config user.email "gitlab-ci@swirlit.dev"
  git add VERSION indezy-server/pom.xml indezy-web/package.json indezy-web/package-lock.json \
    infra/k8s/kustomization.yaml
  git commit -m "release: $APP_VERSION [skip ci]"
  release_revision="$(git rev-parse HEAD)"
  release_tag="v$APP_VERSION"
  git tag --annotate "$release_tag" --message "Indezy $APP_VERSION"

  major="${APP_VERSION%%.*}"
  remainder="${APP_VERSION#*.}"
  minor="${remainder%%.*}"
  next_version="$major.$((minor + 1)).0"
  infra/scripts/set-project-version.sh "$next_version"
  git add VERSION indezy-server/pom.xml indezy-web/package.json indezy-web/package-lock.json
  infra/scripts/commit-deployment.sh "chore: prepare $next_version [skip ci]"
  deploy_revision="$(git rev-parse HEAD)"
  git push origin "HEAD:$CI_DEFAULT_BRANCH" "refs/tags/$release_tag"
  printf 'APP_VERSION=%s\nDEPLOY_REVISION=%s\nRELEASE_REVISION=%s\nRELEASE_TAG=%s\nNEXT_VERSION=%s\n' \
    "$APP_VERSION" "$deploy_revision" "$release_revision" "$release_tag" "$next_version" > release.env

  release_json="$(jq -n --arg tag "$release_tag" --arg name "Indezy $APP_VERSION" \
    --arg description "Published Indezy release $APP_VERSION for production deployment through Argo CD." \
    --arg package_url "${CI_SERVER_URL}/${CI_PROJECT_PATH}/-/packages" \
    '{tag_name:$tag,name:$name,description:$description,assets:{links:[{name:"Generic package artifacts and checksums",url:$package_url,link_type:"package"}]}}')"
  curl --fail --show-error --silent --request POST --header "JOB-TOKEN: $CI_JOB_TOKEN" \
    --header 'Content-Type: application/json' --data "$release_json" \
    "$CI_API_V4_URL/projects/$CI_PROJECT_ID/releases" >/dev/null
}

smoke_curl() {
  local url="$1" deadline response
  deadline=$(( $(date +%s) + 120 ))
  while true; do
    if response="$(curl --fail --silent --show-error --connect-timeout 5 --max-time 15 "$url")"; then
      printf '%s' "$response"
      return 0
    fi
    [[ "$(date +%s)" -lt "$deadline" ]] || return 1
    printf 'Waiting for smoke-check endpoint %s.\n' "$url" >&2
    sleep 5
  done
}

# Whether the revision Argo CD runs deploys this release: its own commit, or a later commit of the default branch that
# still pins its images (another commit may reach main before the deployment ends; a later release changes the tags).
deploys_release() {
  local revision="$1" kustomization
  [[ -n "$revision" ]] || return 1
  [[ "$revision" == "$DEPLOY_REVISION" ]] && return 0
  git cat-file -e "$revision^{commit}" 2>/dev/null ||
    git fetch --quiet --no-tags origin "${CI_DEFAULT_BRANCH:-main}" || return 1
  git merge-base --is-ancestor "$DEPLOY_REVISION" "$revision" 2>/dev/null || return 1
  kustomization="$(git show "$revision:infra/k8s/kustomization.yaml" 2>/dev/null)" || return 1
  [[ "$(grep -A1 -E 'name: registry\.swirlit\.dev/swirl/indezy/indezy-(server|web)$' <<<"$kustomization" |
        grep -cxE "[[:space:]]*newTag: ${APP_VERSION//./\\.}")" -eq 2 ]] || return 1
  printf 'Argo CD runs %s, a later revision still pinning %s.\n' "$revision" "$APP_VERSION"
}

deploy_release() {
  if [[ -f release.env ]]; then
    # shellcheck disable=SC1091
    source release.env
  fi
  : "${DEPLOY_REVISION:?DEPLOY_REVISION is required}"
  : "${APP_VERSION:?APP_VERSION is required}"

  DEPLOY_REVISION="$DEPLOY_REVISION" infra/scripts/check-onboarding-revision.sh deploy
  kubectl apply -f infra/argocd/application.yaml
  kubectl annotate application indezy -n infra argocd.argoproj.io/refresh=hard --overwrite
  deadline=$(( $(date +%s) + 900 ))
  revision=''
  sync=''
  health=''
  while [[ "$(date +%s)" -lt "$deadline" ]]; do
    application="$(kubectl get application indezy -n infra -o json 2>/dev/null || true)"
    revision="$(jq -r '.status.sync.revision // empty' <<<"$application")"
    sync="$(jq -r '.status.sync.status // empty' <<<"$application")"
    health="$(jq -r '.status.health.status // empty' <<<"$application")"
    printf 'Argo CD: revision=%s sync=%s health=%s\n' "${revision:-unknown}" "${sync:-unknown}" "${health:-unknown}"
    [[ "$sync" == Synced && "$health" == Healthy ]] && deploys_release "$revision" && break
    sleep 10
  done
  [[ "$sync" == Synced && "$health" == Healthy ]] && deploys_release "$revision"
  smoke_curl http://indezy-server.apps.svc.cluster.local:8080/api/actuator/health >/dev/null
  smoke_curl http://indezy-web.apps.svc.cluster.local:8080/health >/dev/null
  frontend_index="$(smoke_curl http://indezy-web.apps.svc.cluster.local:8080/)"
  # The build prerenders the presentation page's title (home.meta.title), so match the stable part.
  grep -Fq '<title>Indezy' <<<"$frontend_index"
  grep -Fq '<app-root>' <<<"$frontend_index"
}

case "$phase" in
  publish)
    publish_release
    ;;
  deploy)
    deploy_release
    ;;
  all)
    publish_release
    deploy_release
    ;;
  *)
    printf 'Usage: %s [publish|deploy|all]\n' "$0" >&2
    exit 2
    ;;
esac
