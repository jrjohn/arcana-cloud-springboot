// Jenkinsfile — multibranch pipeline for arcana-cloud-springboot
// Adapted from legacy springboot-app-pipeline (single-branch job polling SCM).
//
// Key differences from the legacy XML-embedded script:
//   * `checkout scm` (no hardcoded branch=main)        — supports every branch + every PR
//   * `pollSCM` trigger removed                        — Jenkins multibranch + GitHub webhook drive triggers
//   * "Push to Registry" + "Arch Qube Metrics" gated   — only main pushes to registry; PR builds stay local
//   * SonarQube gets pullrequest.* params on PRs       — PR-decoration in Sonar UI
//   * `dir("${env.PROJECTS_DIR}/...")` blocks removed  — multibranch uses workspace root

pipeline {
    // agent none at the top on purpose: the executor is taken by the "Pipeline" wrapper
    // stage below, i.e. only AFTER lock('ci-heavy-build') is acquired. With `agent any`
    // here, a build waiting for the lock sat on one of the two Built-In executors doing
    // nothing and starved every other repo's queue (same bug found on android 2026-09-15).
    agent none

    options {
        buildDiscarder(logRotator(numToKeepStr: '20', artifactNumToKeepStr: '1'))
        // PR builds: a newer push aborts the older build (frees executors + locks; Renovate PRs stacked 5 builds 2026-12-09).
        // main / release branches: abortPrevious=false -> queue, never cut a release/sign/push midway.
        disableConcurrentBuilds(abortPrevious: env.CHANGE_ID != null)
        // main goes before every PR of all repos that share this lock; equal priority: first come, first served
        lock(resource: 'ci-heavy-build', priority: env.BRANCH_NAME == 'main' ? 2 : 0)  // serialize whole pipeline across ALL branches: host RAM can't run concurrent springboot builds (testcontainers MySQL OOM -> exit124 rebuild loop, 2026-06-29)
        // After the lock: options nest in this order, so waiting for the lock does not count.
        // Only a backstop for what the limit of the stage "Build" does not cover: the wait for an
        // executor (this build holds the lock meanwhile), the checkout and `post`.
        timeout(time: 12, unit: 'HOURS')
        timestamps()
    }

    environment {
        APP_NAME  = "springboot-app"
        REGISTRY  = "localhost:5000"
        IMAGE_TAG = "${REGISTRY}/arcana/${APP_NAME}"
        VERSION   = "1.0.0"
    }

    stages {
      stage("Pipeline") {
        agent any
        stages {
        // The time limit is on this inner stage because a stage applies its options before it gets its
        // agent: next to `agent`, or in the options at the top, it also counts the wait for a free
        // executor. On 2026-12-28 a build spent two of its three hours waiting like that.
        // Raised 90 -> 150 min for slow contended runs (2026-07-02).
        stage("Build") {
        options { timeout(time: 150, unit: 'MINUTES') }
        stages {
        stage("Checkout") {
            steps {
                checkout scm
                sh 'git log -1 --oneline'
                script {
                    echo "Branch: ${env.BRANCH_NAME ?: 'unknown'}"
                    echo "PR: ${env.CHANGE_ID ?: 'no'} (target: ${env.CHANGE_TARGET ?: 'n/a'})"
                }
            }
        }

        stage("Cleanup Old Images") {
            steps {
                sh '''
                    # keep only the previous build image (layer cache); the
                    # registry holds every build-N tag durably
                    docker images --format '{{.Repository}}:{{.Tag}}' \
                        | grep -E "^${IMAGE_TAG}:build-[0-9]+$" \
                        | sed 's/.*:build-//' | sort -rn | tail -n +2 \
                        | sed "s|^|${IMAGE_TAG}:build-|" \
                        | xargs -r docker rmi 2>/dev/null || true
                    docker compose -f docker-compose.test.yml down \
                        --remove-orphans 2>/dev/null || true
                '''
            }
        }

        stage("Docker Compose Build") {
            steps {
                sh "VERSION=${VERSION} docker compose -f docker-compose.ci.yml build"
                sh "docker tag localhost:5000/arcana/${APP_NAME}:${VERSION} ${IMAGE_TAG}:build-${BUILD_NUMBER}"
                // Push build tag to the registry now, before the long unit-test window,
                // so the integration stages can pull it even if host GC reclaims the
                // local image mid-run (mirrors arcana-cloud-nodejs "Push Build Tag").
                sh "docker push ${IMAGE_TAG}:build-${BUILD_NUMBER}"
            }
        }

        stage("Unit Tests") {
            steps {
                sh 'node --test plugins/arcana-audit-plugin/src/test/js/audit.test.mjs'
                sh '''
                    trap 'docker rm -fv springboot-app-test-${BUILD_NUMBER} >/dev/null 2>&1 || true; docker compose -f docker-compose.test.yml down -v --remove-orphans -t 1 || true' EXIT
                    trap 'exit 143' TERM INT HUP
                    docker rm -fv springboot-app-test-${BUILD_NUMBER} 2>/dev/null || true
                    docker compose -f docker-compose.test.yml run --build --name springboot-app-test-${BUILD_NUMBER} test
                    RC=$?
                    mkdir -p build/reports
                    docker cp springboot-app-test-${BUILD_NUMBER}:/app/build/reports/. build/reports/ 2>/dev/null || true
                    docker rm -fv springboot-app-test-${BUILD_NUMBER} 2>/dev/null || true
                    exit $RC
                '''
            }
        }

        stage("Integration: Layered HTTP") {
            // Serialize this repo's layered-compose stage: main + PR builds share
            // static compose project/network/container names and collide when concurrent.
            options { lock('ci-springboot-layered') }
            steps {
                sh '''
                    export CI_JWT_SECRET="$(openssl rand -hex 32)"
                    export INTERNAL_SERVICE_TOKEN="$(openssl rand -hex 32)"
                    # `down` needs it too: without an image compose rejects the file and removes nothing
                    export SPRINGBOOT_IMAGE="${IMAGE_TAG}:build-${BUILD_NUMBER}"
                    docker compose -p arcana-ci-http -f deployment/layered/docker-compose-ci-http.yml down -v --remove-orphans || true
                    docker compose -p arcana-ci-grpc -f deployment/layered/docker-compose-ci-grpc.yml down -v --remove-orphans || true
                    docker rm -f arcana-ci-mysql-http arcana-ci-redis-http arcana-ci-service-http arcana-ci-controller-http arcana-ci-mysql-grpc arcana-ci-redis-grpc arcana-ci-repository-grpc arcana-ci-service-grpc arcana-ci-controller-grpc 2>/dev/null || true
                    docker compose -p arcana-ci-http -f deployment/layered/docker-compose-ci-http.yml up -d
                    JENKINS_ID=$(hostname)
                    docker network connect arcana-ci-http-net $JENKINS_ID 2>/dev/null || true
                    bash scripts/integration-smoke-test.sh http://arcana-ci-controller-http:8090 http 180
                    docker network disconnect arcana-ci-http-net $JENKINS_ID 2>/dev/null || true
                '''
                // DAST — OBSERVE MODE: ZAP API scan + cross-account authz checks (.safe-qube-authz.yaml)
                // against this stack while it is still up (smoke test passed; teardown is in post).
                // scripts/dast-scan.sh always exits 0 and records safe-qube's rc; any non-zero rc only
                // marks this stage UNSTABLE, never the build. Promote to blocking once CI has a track record.
                withCredentials([usernamePassword(credentialsId: 'github-credentials', usernameVariable: 'SQ_GH_USER', passwordVariable: 'GITHUB_TOKEN')]) {
                    sh 'bash scripts/dast-scan.sh arcana-ci-http-net http://arcana-ci-controller-http:8090 safe-qube-dast-reports'
                }
                archiveArtifacts artifacts: 'safe-qube-dast-reports/**', allowEmptyArchive: true
                script {
                    def dastRc = fileExists('safe-qube-dast-reports/exit-code') ? readFile('safe-qube-dast-reports/exit-code').trim() : 'missing'
                    if (dastRc != '0') {
                        catchError(buildResult: 'SUCCESS', stageResult: 'UNSTABLE') {
                            error("DAST (observe mode): safe-qube dast exit ${dastRc} — see safe-qube-dast-reports")
                        }
                    }
                }
            }
            post {
                always {
                    dir('deployment/layered') {
                        sh '''
                            # A failed smoke test leaves Jenkins on this network, and then it cannot be removed
                            docker network disconnect arcana-ci-http-net "$(hostname)" 2>/dev/null || true
                            SPRINGBOOT_IMAGE=unused CI_JWT_SECRET=unused INTERNAL_SERVICE_TOKEN=unused \
                                docker compose -p arcana-ci-http -f docker-compose-ci-http.yml down -v --remove-orphans || true
                        '''
                    }
                }
            }
        }

        stage("Integration: Layered gRPC") {
            // Serialize this repo's layered-compose stage: main + PR builds share
            // static compose project/network/container names and collide when concurrent.
            options { lock('ci-springboot-layered') }
            steps {
                sh '''
                    export CI_JWT_SECRET="$(openssl rand -hex 32)"
                    export INTERNAL_SERVICE_TOKEN="$(openssl rand -hex 32)"
                    # `down` needs it too: without an image compose rejects the file and removes nothing
                    export SPRINGBOOT_IMAGE="${IMAGE_TAG}:build-${BUILD_NUMBER}"
                    docker compose -p arcana-ci-http -f deployment/layered/docker-compose-ci-http.yml down -v --remove-orphans || true
                    docker compose -p arcana-ci-grpc -f deployment/layered/docker-compose-ci-grpc.yml down -v --remove-orphans || true
                    docker rm -f arcana-ci-mysql-http arcana-ci-redis-http arcana-ci-service-http arcana-ci-controller-http arcana-ci-mysql-grpc arcana-ci-redis-grpc arcana-ci-repository-grpc arcana-ci-service-grpc arcana-ci-controller-grpc 2>/dev/null || true
                    docker compose -p arcana-ci-grpc -f deployment/layered/docker-compose-ci-grpc.yml up -d
                    JENKINS_ID=$(hostname)
                    docker network connect arcana-ci-grpc-net $JENKINS_ID 2>/dev/null || true
                    bash scripts/integration-smoke-test.sh http://arcana-ci-controller-grpc:8090 grpc 270
                    docker network disconnect arcana-ci-grpc-net $JENKINS_ID 2>/dev/null || true
                '''
            }
            post {
                always {
                    dir('deployment/layered') {
                        sh '''
                            # A failed smoke test leaves Jenkins on this network, and then it cannot be removed
                            docker network disconnect arcana-ci-grpc-net "$(hostname)" 2>/dev/null || true
                            SPRINGBOOT_IMAGE=unused CI_JWT_SECRET=unused INTERNAL_SERVICE_TOKEN=unused \
                                docker compose -p arcana-ci-grpc -f docker-compose-ci-grpc.yml down -v --remove-orphans || true
                        '''
                    }
                }
            }
        }

        stage("Integration: K8s HTTP") {
            // Serialize ALL kind/k8s stages host-wide: concurrent kind clusters
            // OOM-killed image imports on the 24G shared host (exit 137).
            options { lock('ci-kind-global') }
            steps {
                sh '''#!/bin/bash
                    export PATH="/var/jenkins_home/bin:${PATH}"
                    kind version || { echo "kind not found"; exit 1; }
                    bash scripts/kind-smoke-test.sh "${IMAGE_TAG}:build-${BUILD_NUMBER}" http 480
                '''
            }
            post {
                always {
                    sh '''#!/bin/bash
                        export PATH="/var/jenkins_home/bin:${PATH}"
                        kind get clusters 2>/dev/null | grep arcana-ci | while read cl; do
                          kind delete cluster --name "$cl" 2>/dev/null || true
                        done
                    '''
                }
            }
        }

        stage("Integration: K8s gRPC") {
            // Serialize ALL kind/k8s stages host-wide: concurrent kind clusters
            // OOM-killed image imports on the 24G shared host (exit 137).
            options { lock('ci-kind-global') }
            steps {
                sh '''#!/bin/bash
                    export PATH="/var/jenkins_home/bin:${PATH}"
                    kind version || { echo "kind not found"; exit 1; }
                    kubectl version --client || true
                    bash scripts/kind-smoke-test.sh "${IMAGE_TAG}:build-${BUILD_NUMBER}" grpc 600
                '''
            }
            post {
                always {
                    sh '''#!/bin/bash
                        export PATH="/var/jenkins_home/bin:${PATH}"
                        kind get clusters 2>/dev/null | grep arcana-ci | while read cl; do
                          kind delete cluster --name "$cl" 2>/dev/null || true
                        done
                    '''
                }
            }
        }

        stage("SonarQube Analysis") {
            steps {
                withSonarQubeEnv('SonarQube') {
                    sh """sonar-scanner -Dsonar.projectKey=springboot-app -Dsonar.scm.disabled=true"""
                    sh '''
                        set -e
                        TOKEN="${SONAR_AUTH_TOKEN:-$SONAR_TOKEN}"
                        RT=.scannerwork/report-task.txt
                        [ -f "$RT" ] || { echo "report-task.txt missing"; exit 1; }
                        CE_TASK_ID=$(grep '^ceTaskId=' "$RT" | cut -d= -f2-)
                        ANALYSIS_ID=""
                        for i in $(seq 1 60); do
                            RESP=$(curl -s -u "$TOKEN:" "$SONAR_HOST_URL/api/ce/task?id=$CE_TASK_ID")
                            ST=$(echo "$RESP" | grep -o '"status":"[A-Z_]*"' | head -1 | cut -d'"' -f4)
                            echo "  CE status: ${ST:-?} (try $i)"
                            if [ "$ST" = "SUCCESS" ]; then ANALYSIS_ID=$(echo "$RESP" | grep -o '"analysisId":"[^"]*"' | head -1 | cut -d'"' -f4); break;
                            elif [ "$ST" = "FAILED" ] || [ "$ST" = "CANCELED" ]; then echo "CE $ST"; exit 1; fi
                            sleep 5
                        done
                        [ -n "$ANALYSIS_ID" ] || { echo "CE timeout"; exit 1; }
                        GATE=$(curl -s -u "$TOKEN:" "$SONAR_HOST_URL/api/qualitygates/project_status?analysisId=$ANALYSIS_ID")
                        GST=$(echo "$GATE" | grep -o '"status":"[A-Z]*"' | head -1 | cut -d'"' -f4)
                        echo "Quality gate: ${GST:-UNKNOWN}"
                        if [ "$GST" != "OK" ]; then echo "$GATE"; exit 1; fi
                    '''
                }
            }
        }

        stage("Safe Qube") {
            // safe-qube (jrjohn/arcana-safe-qube): secrets, dependency CVEs, container/IaC config and
            // Arcana rules. BLOCKING MODE (P3): critical = build fails; below threshold only = UNSTABLE;
            // the report is archived either way. Same DinD-safe shape as Architecture Qube below.
            steps {
                withCredentials([usernamePassword(credentialsId: 'github-credentials', usernameVariable: 'SQ_GH_USER', passwordVariable: 'GITHUB_TOKEN')]) {
                script {
                    def sqRc = sh(returnStatus: true, script: """
                        SQ="arcana-safe-qube-\$(printf '%s' "\${BRANCH_NAME}-\${BUILD_NUMBER}" | tr -c 'A-Za-z0-9_.-' '-')"
                        trap 'docker rm -fv "\$SQ" >/dev/null 2>&1 || true' EXIT
                        # sh skips the EXIT trap when Jenkins stops the step (abort, timeout): make TERM a normal exit
                        trap 'exit 143' TERM INT HUP
                        docker rm -fv "\$SQ" 2>/dev/null || true
                        # Pinned in tools/safe-qube.version; NO :latest fallback (an unpinned image would
                        # change the verdict without a commit here).
                        SQ_IMG="arcana.boo/arcana/safe-qube:\$(tr -d '[:space:]' < tools/safe-qube.version)"
                        docker image inspect "\$SQ_IMG" >/dev/null 2>&1 || docker pull -q "\$SQ_IMG" >/dev/null \\
                            || { echo "\$SQ_IMG not pullable — NOT a pass"; exit 1; }
                        docker create --name "\$SQ" -v /src -v /output "\$SQ_IMG" \\
                            scan /src --framework cloud-springboot --ci --format json,markdown,sarif,pr-comment -o /output >/dev/null
                        tar --exclude=./.git --exclude=./target --exclude=./node_modules --exclude=./build \\
                            --exclude=./.gradle --exclude=./coverage --exclude=./.scannerwork \\
                            --exclude=./arch-qube-reports --exclude=./safe-qube-reports --exclude=./safe-qube-dast-reports \\
                            -C . -cf - . | docker cp - "\$SQ":/src
                        set +e
                        docker start -a "\$SQ"
                        SQ_RC=\$?
                        set -e
                        mkdir -p safe-qube-reports
                        docker cp "\$SQ":/output/. safe-qube-reports/ 2>/dev/null || true
                        # PR builds: one summary comment on the PR (edited on each build). Token via env NAME only.
                        if [ -n "\${CHANGE_ID:-}" ]; then
                            SQ_REPO=\$(printf '%s' "\${CHANGE_URL:-}" | sed -E 's#https://github.com/([^/]+/[^/]+)/pull/.*#\\1#')
                            docker run --rm -e GITHUB_TOKEN --volumes-from "\$SQ" "\$SQ_IMG" \\
                                pr-comment /output/safe-qube-pr-comment.md --repo "\$SQ_REPO" --pr "\$CHANGE_ID" || true
                        fi
                        exit \$SQ_RC
                    """)
                    archiveArtifacts artifacts: 'safe-qube-reports/**', allowEmptyArchive: true
                    // BLOCKING (P3): a critical finding, or a scan that could not run, fails the build;
                    // below threshold without a critical is a warning (UNSTABLE). Exit codes: safe-qube 0.6.0.
                    if (sqRc == 3) {
                        // stage-only warning: a build marked UNSTABLE is reported to GitHub as a FAILED check
                        catchError(buildResult: 'SUCCESS', stageResult: 'UNSTABLE') {
                            error('safe-qube: below threshold (no critical) — see safe-qube-reports')
                        }
                    } else if (sqRc != 0) {
                        error("safe-qube: critical finding or scan failure (exit ${sqRc}) — see safe-qube-reports")
                    }
                }
                }
            }
        }

        stage("Architecture Qube") {
            steps {
                sh '''
                    # Branch in the name: BUILD_NUMBER restarts at 1 on every branch, so two branches building
                    # at once used the same name and one's `docker rm -f` deleted the other's container
                    # (arcana-ios PR-14/PR-15, 2026-09-30: "destination ...:/src must be a directory").
                    AQ="arcana-arch-qube-springboot-$(printf '%s' "${BRANCH_NAME}-${BUILD_NUMBER}" | tr -c 'A-Za-z0-9_.-' '-')"
                    trap 'docker rm -fv "$AQ" >/dev/null 2>&1 || true' EXIT
                    trap 'exit 143' TERM INT HUP
                    docker rm -fv "$AQ" 2>/dev/null || true
                    # Version pinned in tools/arch-qube.version (shared with tools/arch-check.sh).
                    # ghcr.io first (public, multi-arch), then arcana.boo. NO :latest fallback:
                    # an unpinned image changes the verdict without a commit in this repo.
                    AQ_VER="$(tr -d '[:space:]' < tools/arch-qube.version)"
                    AQ_IMG=""
                    for c in "ghcr.io/jrjohn/arch-qube:$AQ_VER" "arcana.boo/arcana/arch-qube:$AQ_VER"; do
                        if docker image inspect "$c" >/dev/null 2>&1 || docker pull -q "$c" >/dev/null 2>&1; then AQ_IMG="$c"; break; fi
                    done
                    [ -n "$AQ_IMG" ] || { echo "arch-qube $AQ_VER image not pullable from ghcr.io or arcana.boo — NOT a pass"; exit 1; }
                    docker create --name "$AQ" --network devops_default \
                        -v /src -v /output \
                        "$AQ_IMG" \
                        scan /src --framework springboot --no-ai --ci \
                        --format json,markdown -o /output --threshold 90 || exit 1
                    tar --exclude=./.git --exclude=./build --exclude=./arch-qube-reports -C . -cf - . \
                        | docker cp - "$AQ":/src || exit 1
                    # sh runs with -e: without set +e a failing scan aborts before the reports are copied out.
                    set +e
                    docker start -a "$AQ"
                    AQ_RC=$?
                    set -e
                    mkdir -p arch-qube-reports
                    docker cp "$AQ":/output/. arch-qube-reports/ 2>/dev/null || true
                    docker rm -fv "$AQ" 2>/dev/null || true
                    exit $AQ_RC
                '''
            }
        }

        stage("Image Info") {
            steps {
                sh "docker images --format 'table {{.Repository}}:{{.Tag}}\\t{{.Size}}' | grep ${APP_NAME} || true"
            }
        }

        stage("Push to Registry") {
            when { branch 'main' }
            steps {
                // Derive the release tag from the registry-durable build-N image.
                // The local :${VERSION} tag may have been reclaimed by host GC during
                // the long build window (build-N is already pushed in Docker Compose
                // Build), so pull build-N back, re-tag, and push the release tag.
                sh "docker pull ${IMAGE_TAG}:build-${BUILD_NUMBER}"
                sh "docker tag ${IMAGE_TAG}:build-${BUILD_NUMBER} ${IMAGE_TAG}:${VERSION}"
                sh "docker push ${IMAGE_TAG}:${VERSION}"
            }
        }

        // Supply chain: sign what was just pushed, BY DIGEST (a tag can be re-pointed;
        // a digest cannot), key-pair cosign, no Rekor upload (private registry, offline
        // verify). Then verify against the COMMITTED public key deployment/cosign.pub
        // (not one derived from the private key) - that verify is a hard gate: if it
        // fails the build fails, so nothing is ever deployed from an image this repo's
        // published key cannot vouch for. Missing credentials -> UNSTABLE (observe mode),
        // never a silent green. Template: arcana-cloud-rust docs/image-signing.md.
        stage("Sign Image") {
            when { branch 'main' }
            environment {
                COSIGN_IMAGE = "gcr.io/projectsigstore/cosign:v2.4.1@sha256:b03690aa52bfe94054187142fba24dc54137650682810633901767d8a3e15b31"
            }
            steps {
                script {
                    try {
                        withCredentials([
                            file(credentialsId: 'cosign-private-key', variable: 'COSIGN_KEY_FILE'),
                            string(credentialsId: 'cosign-password', variable: 'COSIGN_PASSWORD')
                        ]) {
                            sh '''
                                set -eu
                                REF=$(docker inspect --format '{{range .RepoDigests}}{{println .}}{{end}}' "${IMAGE_TAG}:${VERSION}" | grep "^${IMAGE_TAG}@sha256:" | head -1 || true)
                                [ -n "$REF" ] || { echo "no registry digest for ${IMAGE_TAG}:${VERSION}"; exit 1; }
                                echo "signing $REF"
                                # cosign image is distroless (no shell) and this DinD agent has no
                                # workspace bind mounts: ship the key in as a tar via docker cp.
                                KD=$(mktemp -d); C=; trap 'rm -rf "$KD"; [ -z "$C" ] || docker rm -fv "$C" >/dev/null 2>&1 || true' EXIT
                                trap 'exit 143' TERM INT HUP
                                mkdir "$KD/k"; cp "$COSIGN_KEY_FILE" "$KD/k/cosign.key"; chmod 755 "$KD/k"; chmod 644 "$KD/k/cosign.key"
                                cp deployment/cosign.pub "$KD/k/cosign.pub"; chmod 644 "$KD/k/cosign.pub"
                                cosign() {
                                    C=$(docker create --network host -e COSIGN_PASSWORD "$COSIGN_IMAGE" "$@")
                                    rc=0
                                    { tar --no-xattrs -C "$KD" -cf - k | docker cp - "$C":/; } || rc=$?
                                    [ $rc -ne 0 ] || docker start -a "$C" || rc=$?
                                    docker rm -f "$C" >/dev/null 2>&1 || true
                                    return $rc
                                }
                                cosign sign --yes --tlog-upload=false --key /k/cosign.key "$REF"
                                # hard gate: must verify with the committed deployment/cosign.pub
                                cosign verify --insecure-ignore-tlog=true --key /k/cosign.pub "$REF" >/dev/null \
                                    || { echo "SIGNATURE GATE FAILED: $REF does not verify against deployment/cosign.pub"; exit 1; }
                                echo "verified signature on $REF against deployment/cosign.pub"
                            '''
                        }
                    } catch (org.jenkinsci.plugins.credentialsbinding.impl.CredentialNotFoundException e) {
                        unstable("image NOT signed: Jenkins credentials cosign-private-key / cosign-password missing (observe mode)")
                    }
                }
            }
        }

        stage("Arch Qube Metrics") {
            when { branch 'main' }
            steps {
                catchError(buildResult: 'SUCCESS', stageResult: 'SUCCESS') {
                    sh "bash /data/projects/_scripts/arch-qube-metrics.sh \$(pwd) arcana-cloud-springboot || true"
                }
            }
        }
        }
        }
        }
      // post runs on the stage's executor (its sh steps need a node; top-level has none)
      post {
          success {
              echo "Pipeline SUCCESS - ${APP_NAME}:${VERSION} branch=${env.BRANCH_NAME ?: '?'} pr=${env.CHANGE_ID ?: 'no'}"
              sh '''
                  # self-clean: keep only THIS build's image locally; previous
                  # build-N tags stay pullable from the registry
                  docker images --format '{{.Repository}}:{{.Tag}}' \
                      | grep -E "^${IMAGE_TAG}:build-[0-9]+$" \
                      | grep -v ":build-${BUILD_NUMBER}$" \
                      | xargs -r docker rmi 2>/dev/null || true
              '''
          }
          failure { echo "Pipeline FAILED - branch=${env.BRANCH_NAME ?: '?'} pr=${env.CHANGE_ID ?: 'no'}" }
          always  { echo "Build number ${BUILD_NUMBER} done" }
      }
      }
    }
}
