#!/usr/bin/env groovy
/**
 * Simple wrapper step for building a plugin
 */
def call(Map params = [:]) {
  properties([
    disableConcurrentBuilds(abortPrevious: true),
    buildDiscarder(logRotator(numToKeepStr: '5')),
  ])

  def repo = params.containsKey('repo') ? params.repo : null
  def failFast = params.containsKey('failFast') ? params.failFast : true
  def timeoutValue = params.containsKey('timeout') ? params.timeout : 60
  def gitDefaultBranch = params.containsKey('gitDefaultBranch') ? params.gitDefaultBranch : null
  def useArtifactCachingProxy = params.containsKey('useArtifactCachingProxy') ? params.useArtifactCachingProxy : true

  def useContainerAgent = params.containsKey('useContainerAgent') ? params.useContainerAgent : false
  def forkCount = params.containsKey('forkCount') ? params.forkCount : null
  if (forkCount) {
    echo "Running parallel tests with forkCount=${forkCount}"
  }

  Map sonar = params.containsKey('sonar') ? params.sonar as Map : null
  if (sonar != null && !sonar.projectKey) {
    // Conventionally "<organization>_<repo-name>", e.g. "jenkinsci_jira-plugin".
    String repoName = repoNameFromJobName()
    if (repoName) {
      sonar.projectKey = "${sonar.organization ?: 'jenkinsci'}_${repoName}"
    } else {
      error('[buildPlugin] "sonar.projectKey" could not be inferred from JOB_NAME (expected a multibranch job like "<folder>/<repo>/<branch>") and must be specified explicitly, e.g. sonar: [projectKey: "jenkinsci_my-plugin"]')
    }
  }
  if (timeoutValue> 180) {
    echo "Timeout value requested was $timeoutValue, lowering to 180 to avoid Jenkins project's resource abusive consumption"
    timeoutValue = 180
  }

  boolean consumingIncrementals = false
  boolean publishingIncrementals = false
  boolean archivedArtifacts = false
  Map tasks = [failFast: failFast]
  getConfigurations(params).each { config ->
    String label = ''
    String baselabel = ''
    String platform = config.platform
    String jdk = config.jdk
    String jenkinsVersion = config.jenkins

    String stageIdentifier = "${platform}-${jdk}${jenkinsVersion ? '-' + jenkinsVersion : ''}"
    boolean first = tasks.size() == 1
    boolean skipTests = params?.tests?.skip
    boolean addToolEnv = !useContainerAgent

    baselabel = infra.getBuildAgentLabel([
      useContainerAgent: useContainerAgent,
      platform: platform,
      jdk: jdk
    ])

    tasks[stageIdentifier] = {
      int retryCounter = 0
      retry(count: 3, conditions: [kubernetesAgent(handleNonKubernetes: true), nonresumable()]) {
        if (useContainerAgent) {
          label = baselabel
        } else {
          if (retryCounter> 1) {
            // Use a spot instance for the 2 first try [try 0 and 1] and nonspot for third and last [2]
            label = baselabel + ' && nonspot'
          } else {
            label = baselabel + ' && spot'
          }
        }
        retryCounter++
        node(label) {
          // Archive artifacts once with pom declared baseline
          boolean doArchiveArtifacts = !jenkinsVersion && !archivedArtifacts
          if (doArchiveArtifacts) {
            archivedArtifacts = true
          }
          try {
            timeout(timeoutValue) {
              boolean incrementals // cf. JEP-305

              stage("Checkout (${stageIdentifier})") {
                infra.checkoutSCM(repo)
                incrementals = fileExists('.mvn/extensions.xml') &&
                    readFile('.mvn/extensions.xml').contains('git-changelist-maven-extension') &&
                    fileExists('.mvn/maven.config') &&
                    !readFile('.mvn/maven.config').contains('-Pmight-produce-incrementals-with-minimal-flattening')
                final String gitUnavailableMessage = '[buildPlugin] Git CLI may not be available'
                withEnv(["GITUNAVAILABLEMESSAGE=${gitUnavailableMessage}"]) {
                  if (incrementals) {
                    // Incrementals needs 'git status -s' to be empty at start of job
                    if (isUnix()) {
                      sh 'git clean -xffd || echo "$GITUNAVAILABLEMESSAGE"'
                    } else {
                      bat 'git clean -xffd || echo %GITUNAVAILABLEMESSAGE%'
                    }
                  }

                  if (gitDefaultBranch) {
                    withEnv(["GITDEFAULTBRANCH=${gitDefaultBranch}"]) {
                      if (isUnix()) {
                        sh 'git config --global init.defaultBranch "$GITDEFAULTBRANCH" || echo "$GITUNAVAILABLEMESSAGE"'
                      } else {
                        bat 'git config --global init.defaultBranch %GITDEFAULTBRANCH% || echo %GITUNAVAILABLEMESSAGE%'
                      }
                    }
                  }
                }
              }

              String changelistF
              String m2repo

              stage("Build (${stageIdentifier})") {
                m2repo = "${env.HOME}/.m2/repository"
                List<String> mavenOptions = [
                  '--update-snapshots',
                  "-Dmaven.repo.local=$m2repo",
                  '-Dmaven.test.failure.ignore',
                  '-Dspotbugs.failOnError=false',
                  '-Dcheckstyle.failOnViolation=false',
                  '-Dcheckstyle.failsOnError=false',
                  '-Dpmd.failOnViolation=false',
                ]
                // jacoco had file locking issues on Windows, so only running on linux
                if (isUnix()) {
                  mavenOptions += '-Penable-jacoco'
                }
                if (incrementals) {
                  // set changelist and activate produce-incrementals profile
                  mavenOptions += '-Dset.changelist'
                  if (doArchiveArtifacts) {
                    // ask Maven for the value of -rc999.abc123def456
                    changelistF = "${pwd tmp: true}/changelist"
                    mavenOptions += "help:evaluate -Dexpression=changelist -Doutput=$changelistF"
                  }
                }
                if (fileExists('consume-incrementals')) {
                  consumingIncrementals = true
                } else {
                  echo 'Forbidding use of Incremental dependencies. If you need to consume Incrementals, add a file named `consume-incrementals` to the repository root. (Contents arbitrary but conventionally a list of upstream PRs.) Then keep this PR in draft until the dependency has been switched to a release version and the marker file can be removed.'
                  mavenOptions += '-P-consume-incrementals'
                }
                if (jenkinsVersion) {
                  mavenOptions += "-Djenkins.version=${jenkinsVersion} -Daccess-modifier-checker.failOnError=false"
                }
                if (skipTests) {
                  mavenOptions += '-DskipTests'
                }
                if (forkCount) {
                  mavenOptions += "-DforkCount=${forkCount}"
                }
                mavenOptions += 'clean install'
                def pit = params?.pit as Map ?: [:]
                def runWithPit = pit.containsKey('skip') && !pit['skip'] // use same convention as in tests.skip
                if (runWithPit && first) {
                  mavenOptions += '-Ppit'
                }
                try {
                  infra.runMaven(mavenOptions, jdk, null, addToolEnv, useArtifactCachingProxy)
                } finally {
                  if (!skipTests) {
                    junit(
                        testResults: '**/target/surefire-reports/**/*.xml,**/target/failsafe-reports/**/*.xml,**/target/invoker-reports/**/*.xml',
                        testDataPublishers: [attachments()],
                    )
                    if (first) {
                      discoverReferenceBuild()
                      // Default configuration for JaCoCo can be overwritten using a `jacoco` parameter (map).
                      // Configuration see: https://www.jenkins.io/doc/pipeline/steps/code-coverage-api/#recordcoverage-record-code-coverage-results
                      Map jacocoArguments = [tools: [[parser: 'JACOCO', pattern: '**/jacoco/jacoco.xml']], sourceCodeRetention: 'MODIFIED']
                      if (params?.jacoco) {
                        jacocoArguments.putAll(params.jacoco as Map)
                      }
                      recordCoverage jacocoArguments
                      if (pit) {
                        Map pitArguments = [tools: [[parser: 'PIT', pattern: '**/pit-reports/mutations.xml']], id: 'pit', name: 'Mutation Coverage', sourceCodeRetention: 'MODIFIED']
                        pitArguments.putAll(pit)
                        pitArguments.remove('skip')
                        recordCoverage(pitArguments)
                      }
                    }
                  }
                }
              }

              stage("Archive (${stageIdentifier})") {
                if (failFast && currentBuild.result == 'UNSTABLE') {
                  error 'There were test failures; halting early'
                }

                if (first) {
                  if (skipTests) {
                    // otherwise the reference build has been computed already
                    discoverReferenceBuild()
                  }
                  echo "Recording static analysis results on '${stageIdentifier}'"

                  recordIssues(
                      enabledForFailure: true,
                      tool: mavenConsole(),
                      skipBlames: true,
                      trendChartType: 'TOOLS_ONLY'
                  )
                  recordIssues(
                      qualityGates: [[threshold: 1, type: 'TOTAL', unstable: true]],
                      tools: [esLint(pattern: '**/target/eslint-warnings.xml')],
                      enabledForFailure: true,
                      sourceCodeEncoding: 'UTF-8',
                      skipBlames: true,
                      trendChartType: 'TOOLS_ONLY')
                  recordIssues(
                      enabledForFailure: true,
                      tools: [java(), javaDoc()],
                      filters: [excludeFile('.*Assert.java')],
                      sourceCodeEncoding: 'UTF-8',
                      skipBlames: true,
                      trendChartType: 'TOOLS_ONLY'
                  )

                  // Default configuration for SpotBugs can be overwritten using a `spotbugs`, `checkstyle', etc. parameter (map).
                  // Configuration see: https://github.com/jenkinsci/warnings-ng-plugin/blob/master/doc/Documentation.md#configuration
                  Map spotbugsArguments = [tool: spotBugs(pattern: '**/target/spotbugsXml.xml,**/target/findbugsXml.xml'),
                    sourceCodeEncoding: 'UTF-8',
                    skipBlames: true,
                    trendChartType: 'TOOLS_ONLY',
                    qualityGates: [[threshold: 1, type: 'NEW', unstable: true]]]
                  if (params?.spotbugs) {
                    spotbugsArguments.putAll(params.spotbugs as Map)
                  }
                  recordIssues spotbugsArguments

                  Map checkstyleArguments = [tool: checkStyle(pattern: '**/target/**/checkstyle-result.xml'),
                    sourceCodeEncoding: 'UTF-8',
                    skipBlames: true,
                    trendChartType: 'TOOLS_ONLY',
                    qualityGates: [[threshold: 1, type: 'TOTAL', unstable: true]]]
                  if (params?.checkstyle) {
                    checkstyleArguments.putAll(params.checkstyle as Map)
                  }
                  recordIssues checkstyleArguments

                  Map pmdArguments = [tool: pmdParser(pattern: '**/target/**/pmd.xml'),
                    sourceCodeEncoding: 'UTF-8',
                    skipBlames: true,
                    trendChartType: 'NONE']
                  if (params?.pmd) {
                    pmdArguments.putAll(params.pmd as Map)
                  }
                  recordIssues pmdArguments

                  Map cpdArguments = [tool: cpd(pattern: '**/target/**/cpd.xml'),
                    sourceCodeEncoding: 'UTF-8',
                    skipBlames: true,
                    trendChartType: 'NONE']
                  if (params?.cpd) {
                    cpdArguments.putAll(params.cpd as Map)
                  }
                  recordIssues cpdArguments

                  recordIssues(
                      enabledForFailure: true, tool: taskScanner(
                          includePattern: '**/*.java',
                          excludePattern: '**/target/**',
                          highTags: 'FIXME',
                          normalTags: 'TODO'),
                      sourceCodeEncoding: 'UTF-8',
                      skipBlames: true,
                      trendChartType: 'NONE'
                  )
                  if (failFast && currentBuild.result == 'UNSTABLE') {
                    error 'Static analysis quality gates not passed; halting early'
                  }
                  /*
                   * If the current build was successful, we send the commits to Launchable so that
                   * the result can be consumed by a Launchable build in the future. We do not
                   * attempt to record commits for non-incrementalified plugins because such
                   * plugins' PR builds could not be consumed by anything else anyway, and all
                   * plugins currently in the BOM are incrementalified.
                   */
                  if (incrementals && currentBuild.currentResult == 'SUCCESS' && useContainerAgent) {
                    withCredentials([string(credentialsId: 'launchable-jenkins-bom', variable: 'LAUNCHABLE_TOKEN')]) {
                      if (isUnix()) {
                        sh 'launchable verify && launchable record commit'
                      } else {
                        bat 'launchable verify && launchable record commit'
                      }
                    }
                  }

                  /*
                   * Optional SonarCloud CI-based analysis, opt-in via the `sonar` parameter.
                   * Runs once per build (first platform/jdk/jenkinsVersion combination only) and only on
                   * Linux agents, since JaCoCo coverage (consumed by the Sonar scanner) is Linux-only in
                   * this library. Reuses the jacoco.xml already produced by the Build stage's
                   * `-Penable-jacoco clean install` -- no need to re-run tests or `jacoco:report` here.
                   * Runs as a separate Maven invocation, scoped to its own `withCredentials` block, to
                   * keep the SONAR_TOKEN credential's exposure window as small as possible.
                   */
                  if (sonar && isUnix()) {
                    echo "Running SonarCloud analysis on '${stageIdentifier}'"
                    /*
                     * Pull-request parameters (sonar.pullrequest.key/branch/base) are deliberately not
                     * passed here: the scanner auto-detects them from CHANGE_ID/CHANGE_BRANCH/CHANGE_TARGET
                     * on Jenkins, and interpolating the (contributor-controlled) branch name into the shell
                     * command would allow command injection while SONAR_TOKEN is in scope.
                     */
                    List<String> sonarOptions = [
                      "-Dmaven.repo.local=$m2repo",
                      "-Dsonar.organization=${sonar.organization ?: 'jenkinsci'}",
                      "-Dsonar.projectKey=${sonar.projectKey}",
                      '-Dsonar.coverage.jacoco.xmlReportPaths=target/site/jacoco/jacoco.xml',
                      '-Dsonar.scanner.skipJreProvisioning=true',
                    ]
                    if (sonar.qualityGateWait) {
                      sonarOptions += '-Dsonar.qualitygate.wait=true'
                    }
                    sonarOptions += 'org.sonarsource.scanner.maven:sonar-maven-plugin:5.9.0.7382:sonar'

                    if (env.CHANGE_ID) {
                      // PR checkouts only fetch refs/pull/<id>/head; the scanner needs the target branch to compute changed lines.
                      // CHANGE_TARGET is expanded by the shell, not Groovy, to keep it out of the command string.
                      sh 'git fetch --no-tags --force origin "+refs/heads/${CHANGE_TARGET}:refs/remotes/origin/${CHANGE_TARGET}" || echo "WARNING: could not fetch target branch \'${CHANGE_TARGET}\' for SonarCloud analysis"'
                    }

                    catchError(message: 'SonarCloud analysis failed', buildResult: 'UNSTABLE', stageResult: 'UNSTABLE', catchInterruptions: false) {
                      withCredentials([string(credentialsId: 'jenkins-infra-sonarcloud-bot-sonarcloud-token', variable: 'SONAR_TOKEN')]) {
                        infra.runMaven(sonarOptions, jdk, null, addToolEnv, useArtifactCachingProxy)
                      }
                    }
                  }
                } else {
                  echo "Skipping static analysis results for ${stageIdentifier}"
                }
                if (doArchiveArtifacts) {
                  if (incrementals) {
                    String changelist = readFile(changelistF)
                    dir(m2repo) {
                      fingerprint '**/*-rc*.*/*-rc*.*' // includes any incrementals consumed
                      archiveArtifacts artifacts: "**/*$changelist/*$changelist*",
                      excludes: '**/*.lastUpdated',
                      allowEmptyArchive: true // in case we forgot to reincrementalify
                    }
                    publishingIncrementals = true
                  } else {
                    archiveArtifacts artifacts: '**/target/*.hpi,**/target/*.jpi,**/target/*.jar', fingerprint: true
                  }
                }
              }
            }
          } catch (e) {
            if (doArchiveArtifacts) {
              // This attempt did not get to archive (e.g. its agent was reclaimed): let the retried attempt do it,
              // so that it also publishes the incrementals.
              archivedArtifacts = false
            }
            throw e
          } finally {
            if (hasDockerLabel()) {
              if (isUnix()) {
                sh 'docker system prune --force --all || echo "Failed to cleanup docker images"'
              } else {
                bat 'docker system prune --force --all || echo "Failed to cleanup docker images"'
              }
            }
          }
        }
      }
    }
  }

  parallel(tasks)
  if (publishingIncrementals) {
    infra.maybePublishIncrementals()
  }
  if (consumingIncrementals) {
    stage('Consumed incrementals') {
      publishChecks name: 'consume-incrementals',
      title: 'This build consumed Incremental dependencies',
      summary: 'The build is unstable by design while this change depends on unreleased changes in other components. ' +
      'Once those dependencies are released, switch to the released versions and remove the `consume-incrementals` file.',
      conclusion: 'FAILURE'
      unstable "This build consumed Incremental dependencies. Remove the 'consume-incrementals' file before readying for review."
    }
  }
}

private void discoverReferenceBuild() {
  String repoName = repoNameFromJobName()
  if (repoName) {
    discoverGitReferenceBuild(scm: repoName)
  }
}

// JOB_NAME for a multibranch job follows "<folder>/<repo>/<branch>", e.g. "Plugins/jira-plugin/master".
private String repoNameFromJobName() {
  def folders = env.JOB_NAME?.split('/')
  return (folders != null && folders.length> 1) ? folders[1] : null
}

boolean hasDockerLabel() {
  env.NODE_LABELS?.contains('docker')
}

List<Map<String, String>> getConfigurations(Map params) {
  boolean explicit = params.containsKey('configurations') && params.configurations != null
  boolean implicit = params.containsKey('platforms') || params.containsKey('jdkVersions') || params.containsKey('jenkinsVersions')

  if (explicit && implicit) {
    error '"configurations" option can not be used with either "platforms", "jdkVersions" or "jenkinsVersions"'
  }

  def configs = params.configurations
  configs.each { c ->
    if (!c.platform) {
      error("Configuration field \"platform\" must be specified: $c")
    }
    if (!c.jdk) {
      error("Configuration field \"jdk\" must be specified: $c")
    }
  }

  if (explicit) {
    return params.configurations
  }

  def platforms = params.containsKey('platforms') ? params.platforms : ['linux', 'windows']
  def jdkVersions = params.containsKey('jdkVersions') ? params.jdkVersions : ['8']
  def jenkinsVersions = params.containsKey('jenkinsVersions') ? params.jenkinsVersions : [null]

  def ret = []
  for (p in platforms) {
    for (jdk in jdkVersions) {
      for (jenkins in jenkinsVersions) {
        ret << [
          'platform': p,
          'jdk': jdk,
          'jenkins': jenkins,
        ]
      }
    }
  }
  return ret
}
