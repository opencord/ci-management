// Copyright 2017-2024 Open Networking Foundation (ONF) and the ONF Contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

/* docker-publish pipeline */
pipeline {

  /* executor is determined by JJB */
  agent {
    label "${params.buildNode}"
  }
  stages {

    stage('checkout') {
      steps {
        script {
          // Webhook builds publish either a release tag or a merged branch.
          String pushedRef = env.ref ?: ''
          Boolean webhookTagBuild = pushedRef.startsWith('refs/tags/')
          if (webhookTagBuild) {
            // Never let an arbitrary tag (e.g. 'master') overwrite branch images.
            if (!(pushedRef ==~ /refs\/tags\/v?[0-9]+\.[0-9]+\.[0-9]+(-dev[0-9]+)?/)) {
              error("Refusing to publish non-release tag ${pushedRef}")
            }
            env.BUILD_REF = pushedRef
            env.EXPECTED_SHA = env.tagCommitHash ?: ''
            // remove leading 'v' on golang-style tags
            env.IMAGE_TAG = pushedRef.replaceFirst('^refs/tags/v?', '')
          } else if (env.mergeCommitHash) {
            env.BUILD_REF = env.mergeCommitHash
            env.EXPECTED_SHA = env.mergeCommitHash
            env.IMAGE_TAG = env.mergeBranch ?: 'master'
          } else {
            // Manual runs: a release tag ref is tagged by version and a branch
            // gitRef by its name, so tag builds never overwrite branch images
            // unless branchName is set explicitly.
            env.BUILD_REF = params.gitRef
            env.EXPECTED_SHA = ''
            String manualTag = (params.gitRef ?: '').replaceFirst('^refs/tags/', '')
            if (params.branchName) {
              env.IMAGE_TAG = params.branchName
            } else if (manualTag ==~ /v?[0-9]+\.[0-9]+\.[0-9]+(-dev[0-9]+)?/) {
              env.IMAGE_TAG = manualTag.replaceFirst('^v', '')
            } else if (params.gitRef ==~ /[A-Za-z][A-Za-z0-9._-]*/ && !(params.gitRef ==~ /[0-9a-f]{7,40}/)) {
              // gitRef names a branch (e.g. the default 'master')
              env.IMAGE_TAG = params.gitRef
            } else {
              error('Set branchName for manual builds of a commit or non-release tag')
            }
          }
        }
        checkout([
          $class: 'GitSCM',
          userRemoteConfigs: [[
            url: "${params.gitUrl}",
            refspec: '+refs/heads/*:refs/remotes/origin/* +refs/tags/*:refs/tags/*'
          ]],
          branches: [[ name: env.BUILD_REF ]],
          extensions: [
            [$class: 'WipeWorkspace'],
            [$class: 'RelativeTargetDirectory', relativeTargetDir: "${params.projectName}"],
            [$class: 'CloneOption', depth: 0, noTags: false, reference: '', shallow: false],
            [$class: 'SubmoduleOption', recursiveSubmodules: true],
          ],
        ])
        script {
          sh """
            set -eu
            cd "$projectName"
            if [ -n "\${EXPECTED_SHA:-}" ]; then
              test "\$(git rev-parse HEAD)" = "\$EXPECTED_SHA"
              case "\$BUILD_REF" in
                refs/tags/*)
                  test "\$(git rev-parse "\$BUILD_REF^{commit}")" = "\$EXPECTED_SHA"
                  ;;
              esac
            fi
          """
          // Webhook tag builds publish only the validated triggering tag. Other
          // builds (merges and manual runs) also publish release-format tags
          // that point at HEAD.
          Boolean webhookTagBuild = (env.ref ?: '').startsWith('refs/tags/')
          env.GIT_TAGS = webhookTagBuild ? '' : sh(
            script: '''
              cd "$projectName"
              git tag -l --points-at HEAD \\
                | grep -E '^v?[0-9]+[.][0-9]+[.][0-9]+(-dev[0-9]+)?$' || true
            ''',
            returnStdout: true).trim()
        }
      }
    }

    stage('build'){
      steps {
        sh( script: """
          #!/usr/bin/env bash
          set -eu -o pipefail

          # checked out in a subdir so the log can be in WORKSPACE
          cd "$projectName"

          # set registry/repository variables
          export DOCKER_REGISTRY="$dockerRegistry"
          export DOCKER_REPOSITORY="$dockerRepo/"

          # Webhook-derived values are read from the environment, never
          # interpolated into this script.
          # Build w/branch
          echo "Building image with branch"
          $extraEnvironmentVars DOCKER_TAG="\$IMAGE_TAG" make docker-build 2>&1 | tee "$WORKSPACE/docker-build.log"

          # Build w/tags if they exist
          set -f
          for tag in \${GIT_TAGS:-}
          do
            # remove leading 'v' on funky golang tags
            clean_tag="\${tag#v}"
            echo "Building image with tag: \$clean_tag (should reuse cached layers)"
            $extraEnvironmentVars DOCKER_TAG="\$clean_tag" make docker-build
          done
        """)
      }
    }

    stage('push'){
      steps {
        script {
          withDockerRegistry([credentialsId: 'docker-artifact-push-credentials']) {
            sh( script:"""
              #!/usr/bin/env bash
              set -eu -o pipefail

              # checked out in a subdir so the log can be in WORKSPACE
              cd "$projectName"

              # set registry/repository variables
              export DOCKER_REGISTRY="$dockerRegistry"
              export DOCKER_REPOSITORY="$dockerRepo/"

              # Push w/branch
              echo "Pushing image with branch"
              $extraEnvironmentVars DOCKER_TAG="\$IMAGE_TAG" make docker-push 2>&1 | tee "$WORKSPACE/docker-push.log"

              # Push w/tags if they exist
              set -f
              for tag in \${GIT_TAGS:-}
              do
                # remove leading 'v' on funky golang tags
                clean_tag="\${tag#v}"
                echo "Pushing image with tag: \$clean_tag (should reuse cached layers)"
                $extraEnvironmentVars DOCKER_TAG="\$clean_tag" make docker-push
              done
            """)
          }
        }
      }
    }
  }

  post {
    always {
      archiveArtifacts artifacts: 'docker-*.log', fingerprint: true
      deleteDir()
    }
    failure {
      step([$class: 'Mailer', notifyEveryUnstableBuild: true, recipients: "${params.maintainers}", sendToIndividuals: false])
    }
  }
}
