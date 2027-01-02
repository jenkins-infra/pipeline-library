import mock.CurrentBuild
import mock.Infra
import org.junit.Before
import org.junit.Test
import static org.junit.Assert.assertEquals
import static org.junit.Assert.assertFalse
import static org.junit.Assert.assertNotNull
import static org.junit.Assert.assertNull
import static org.junit.Assert.assertTrue

class BuildPluginStepTests extends BaseTest {
  static final String scriptName = 'vars/buildPlugin.groovy'

  @Override
  @Before
  void setUp() throws Exception {
    super.setUp()
    // It is expected to be on Maven by default. Override this behavior when you need to specialize
    helper.registerAllowedMethod('fileExists', [String.class], { s ->
      return s.equals('pom.xml')
    })
    env.NODE_LABELS = 'docker'
    env.JOB_NAME = 'build/plugin/test'
    // Testing by default on the primary branch
    env.BRANCH_IS_PRIMARY = true
  }

  @Test
  void test_getConfigurations_with_implicit_and_explicit() throws Exception {
    def script = loadScript(scriptName)
    try {
      // parameters are set to random values
      script.getConfigurations(configurations: true, platforms: true)
    } catch(e) {
      //NOOP
    }
    printCallStack()
    assertTrue(assertMethodCallContainsPattern('error', 'can not be used'))
    assertJobStatusFailure()
  }

  @Test
  void test_getConfigurations_explicit_without_platform() throws Exception {
    def script = loadScript(scriptName)
    try {
      script.getConfigurations(configurations: [[jdk: '1.8']])
    } catch(e) {
      //NOOP
    }
    printCallStack()
    assertTrue(assertMethodCallContainsPattern('error', 'Configuration field "platform" must be specified: [jdk:1.8]'))
    assertJobStatusFailure()
  }

  @Test
  void test_getConfigurations_explicit_without_jdk() throws Exception {
    def script = loadScript(scriptName)
    try {
      script.getConfigurations(configurations: [[platform: 'linux']])
    } catch(e) {
      //NOOP
    }
    printCallStack()
    assertTrue(assertMethodCallContainsPattern('error','Configuration field "jdk" must be specified: [platform:linux]'))
    assertJobStatusFailure()
  }

  @Test
  void test_getConfigurations_without_parameters() throws Exception {
    def script = loadScript(scriptName)
    def configurations = script.getConfigurations([:])

    def expected = [
      ['platform': 'linux', 'jdk': '8', 'jenkins': null],
      ['platform': 'windows', 'jdk': '8', 'jenkins': null],
    ]
    assertEquals(expected, configurations)
    printCallStack()
    assertJobStatusSuccess()
  }

  @Test
  void test_getConfigurations_implicit_with_platforms() throws Exception {
    def script = loadScript(scriptName)
    def configurations = script.getConfigurations(platforms: ['bar', 'foo'])
    println configurations
    assertEquals(configurations.size(), 2)
    assertNotNull(configurations.find {it.platform.equals('bar')})
    assertNotNull(configurations.find {it.platform.equals('foo')})
    printCallStack()
    assertJobStatusSuccess()
  }

  @Test
  void test_getConfigurations_implicit_with_jenkinsVersions() throws Exception {
    def script = loadScript(scriptName)
    def configurations = script.getConfigurations(jenkinsVersions: ['1.x', '2.x'])
    assertEquals(configurations.size(), 4)
    assertNotNull(configurations.find{it.jenkins.equals('1.x')})
    assertNotNull(configurations.find{it.jenkins.equals('2.x')})
    printCallStack()
    assertJobStatusSuccess()
  }

  @Test
  void test_getConfigurations_implicit_with_jdkVersions() throws Exception {
    def script = loadScript(scriptName)
    def configurations = script.getConfigurations(jdkVersions: ['1.4', '1.3'])
    assertEquals(configurations.size(), 4)
    assertNotNull(configurations.find{it.jdk.equals('1.4')})
    assertNotNull(configurations.find{it.jdk.equals('1.3')})
    printCallStack()
    assertJobStatusSuccess()
  }

  @Test
  void test_hasDockerLabel() throws Exception {
    def script = loadScript(scriptName)
    def value = script.hasDockerLabel()
    printCallStack()
    assertTrue(value)
  }

  @Test
  void test_buildPlugin_with_defaults() throws Exception {
    def script = loadScript(scriptName)
    // when running without any parameters
    script.call([:])
    printCallStack()
    // then it runs a stage in a linux VM by default
    assertTrue(assertMethodCallContainsPattern('node', 'linux-8-false'))
    // then it runs a stage in a Windows VM by default
    assertTrue(assertMethodCallContainsPattern('node', 'windows-8-false'))
    // then it runs the junit step by default
    assertTrue(assertMethodCall('junit'))
    // then it runs the junit step with the maven test format
    assertTrue(assertMethodCallContainsPattern('junit', '**/target/surefire-reports/**/*.xml,**/target/failsafe-reports/**/*.xml'))
    // then it does not report consuming incrementals
    assertFalse(assertMethodCallContainsPattern('stage', 'Consumed incrementals'))
    assertFalse(assertMethodCall('publishChecks'))
    assertJobStatusSuccess()
  }

  @Test
  void test_buildPlugin_with_container_agents() throws Exception {
    def script = loadScript(scriptName)
    // when running with useContainerAgent set to true
    script.call([useContainerAgent: true])
    printCallStack()
    // then it runs a stage in a linux container by default
    assertTrue(assertMethodCallContainsPattern('node', 'linux-8-true'))
    // then it runs a stage in a Windows container by default
    assertTrue(assertMethodCallContainsPattern('node', 'windows-8-true'))
    assertJobStatusSuccess()
  }

  @Test
  void test_buildPlugin_with_forkCount() throws Exception {
    def script = loadScript(scriptName)
    // Run with forkCount=1C
    script.call([forkCount: '1C'])
    printCallStack()
    // and confirm expected message is output
    assertTrue(assertMethodCallContainsPattern('echo', 'Running parallel tests with forkCount'))
    assertJobStatusSuccess()
  }

  @Test
  void test_buildPlugin_without_forkCount() throws Exception {
    def script = loadScript(scriptName)
    // Run without forkCount
    script.call()
    printCallStack()
    // and confirm forkCount message is not output
    assertFalse(assertMethodCallContainsPattern('echo', 'Running parallel tests with forkCount'))
    assertJobStatusSuccess()
  }

  @Test
  void test_buildPlugin_with_customplatforms() throws Exception {
    def script = loadScript(scriptName)
    // when running with useContainerAgent set to true
    script.call(platforms: ['openbsd', 'maven-windows-experimental'])
    printCallStack()
    // then it runs a stage in an openbsd node
    assertTrue(assertMethodCallContainsPattern('node', 'openbsd-8-false'))
    // then it runs a stage in a maven-windows-experimental node with a warning message
    assertTrue(assertMethodCallContainsPattern('node', 'maven-windows-experimental-8-false'))
    assertJobStatusSuccess()
  }

  @Test
  void test_buildPlugin_with_timeout() throws Exception {
    def script = loadScript(scriptName)
    script.call(timeout: 300)
    printCallStack()
    assertTrue(assertMethodCallContainsPattern('echo', 'lowering to 180'))
    assertJobStatusSuccess()
  }

  @Test
  void test_buildPlugin_without_tests() throws Exception {
    def script = loadScript(scriptName)
    script.call(tests: [skip: true])
    printCallStack()
    // the junit step is disabled
    assertFalse(assertMethodCall('junit'))
    assertJobStatusSuccess()
  }

  @Test
  void test_buildPlugin_with_build_error() throws Exception {
    def script = loadScript(scriptName)
    binding.setProperty('infra', new Infra(buildError: true))
    try {
      script.call([:])
    } catch (ignored) {
      // intentionally left empty
    }
    printCallStack()
    // it runs the junit step
    assertTrue(assertMethodCall('junit'))
    assertJobStatusFailure()
  }

  @Test
  void test_buildPlugin_with_failfast_and_unstable() throws Exception {
    def script = loadScript(scriptName)
    // when running with fail fast and it's UNSTABLE
    binding.setProperty('currentBuild', new CurrentBuild('UNSTABLE'))
    try {
      script.call(failFast: true)
    } catch(e) {
      //NOOP
    }
    printCallStack()
    // then throw an error
    assertTrue(assertMethodCallContainsPattern('error', 'There were test failure'))
    assertJobStatusFailure()
  }

  @Test
  void test_buildPlugin_with_warnings_ng() throws Exception {
    def script = loadScript(scriptName)
    script.call()
    printCallStack()

    assertTrue(assertMethodCall('mavenConsole'))
    assertTrue(assertMethodCallContainsPattern('recordIssues', '{enabledForFailure=true, tool=maven, skipBlames=true, trendChartType=TOOLS_ONLY}'))

    assertTrue(assertMethodCall('java'))
    assertTrue(assertMethodCall('javaDoc'))
    assertTrue(assertMethodCallContainsPattern('recordIssues', '{enabledForFailure=true, tools=[java, javadoc], filters=[true], sourceCodeEncoding=UTF-8, skipBlames=true, trendChartType=TOOLS_ONLY}'))

    assertTrue(assertMethodCall('spotBugs'))
    assertTrue(assertMethodCallContainsPattern('recordIssues', '{tool=spotbugs, sourceCodeEncoding=UTF-8, skipBlames=true, trendChartType=TOOLS_ONLY, qualityGates=[{threshold=1, type=NEW, unstable=true}]}'))

    assertTrue(assertMethodCall('checkStyle'))
    assertTrue(assertMethodCallContainsPattern('recordIssues', '{tool=checkstyle, sourceCodeEncoding=UTF-8, skipBlames=true, trendChartType=TOOLS_ONLY, qualityGates=[{threshold=1, type=TOTAL, unstable=true}]}'))

    assertTrue(assertMethodCall('pmdParser'))
    assertTrue(assertMethodCallContainsPattern('recordIssues', '{tool=pmd, sourceCodeEncoding=UTF-8, skipBlames=true, trendChartType=NONE}'))

    assertTrue(assertMethodCall('cpd'))
    assertTrue(assertMethodCallContainsPattern('recordIssues', '{tool=cpd, sourceCodeEncoding=UTF-8, skipBlames=true, trendChartType=NONE}'))


    assertTrue(assertMethodCallContainsPattern('taskScanner', '{includePattern=**/*.java, excludePattern=**/target/**, highTags=FIXME, normalTags=TODO}'))
    assertTrue(assertMethodCallContainsPattern('recordIssues', '{enabledForFailure=true, tool=tasks, sourceCodeEncoding=UTF-8, skipBlames=true, trendChartType=NONE}'))
  }

  @Test
  void test_buildPlugin_with_warnings_ng_and_thresholds() throws Exception {
    def script = loadScript(scriptName)
    script.call(spotbugs: [
      qualityGates: [
        [threshold: 3, type: 'TOTAL', unstable: true],
        [threshold: 4, type: 'NEW', unstable: true],
      ],
      sourceCodeEncoding: 'UTF-16'])
    printCallStack()

    assertTrue(assertMethodCallContainsPattern('recordIssues', '{tool=spotbugs, sourceCodeEncoding=UTF-16, skipBlames=true, trendChartType=TOOLS_ONLY, qualityGates=[{threshold=3, type=TOTAL, unstable=true}, {threshold=4, type=NEW, unstable=true}]}'))
  }

  @Test
  void test_buildPlugin_with_warnings_ng_and_checkstyle() throws Exception {
    def script = loadScript(scriptName)
    script.call(checkstyle: [
      qualityGates: [
        [threshold: 3, type: 'TOTAL', unstable: true],
        [threshold: 4, type: 'NEW', unstable: true],
      ],
      filters: '[includeFile(\'MyFile.*.java\'), excludeCategory(\'WHITESPACE\')]'])
    printCallStack()

    assertTrue(assertMethodCallContainsPattern('recordIssues', '{tool=checkstyle, sourceCodeEncoding=UTF-8, skipBlames=true, trendChartType=TOOLS_ONLY, qualityGates=[{threshold=3, type=TOTAL, unstable=true}, {threshold=4, type=NEW, unstable=true}], filters=[includeFile(\'MyFile.*.java\'), excludeCategory(\'WHITESPACE\')]}'))
  }

  @Test
  void test_buildPlugin_with_warnings_ng_and_pmd_chart() throws Exception {
    def script = loadScript(scriptName)
    script.call(pmd: [trendChartType: 'TOOLS_ONLY'])
    printCallStack()

    assertTrue(assertMethodCallContainsPattern('recordIssues', '{tool=pmd, sourceCodeEncoding=UTF-8, skipBlames=true, trendChartType=TOOLS_ONLY}'))
  }

  @Test
  void test_buildPlugin_with_warnings_ng_and_cpd() throws Exception {
    def script = loadScript(scriptName)
    script.call(cpd: [enabledForFailure: true])
    printCallStack()

    assertTrue(assertMethodCallContainsPattern('recordIssues', '{tool=cpd, sourceCodeEncoding=UTF-8, skipBlames=true, trendChartType=NONE, enabledForFailure=true}'))
  }

  @Test
  void test_buildPlugin_with_record_coverage_defaults() throws Exception {
    def script = loadScript(scriptName)
    script.call()
    printCallStack()

    assertTrue(assertMethodCall('recordCoverage'))
    assertDefaultRecordCoverageWithJaCoCo()
  }

  private assertDefaultRecordCoverageWithJaCoCo() {
    assertTrue(assertMethodCallContainsPattern('recordCoverage', '{tools=[{parser=JACOCO, pattern=**/jacoco/jacoco.xml}], sourceCodeRetention=MODIFIED}'))
  }

  @Test
  void test_buildPlugin_with_record_coverage_custom() throws Exception {
    def script = loadScript(scriptName)
    script.call(jacoco: [sourceCodeRetention: 'EVERY_BUILD', sourceDirectories: [[path: 'plugin/src/main/java']]])
    printCallStack()

    assertTrue(assertMethodCall('recordCoverage'))
    assertTrue(assertMethodCallContainsPattern('recordCoverage', '{tools=[{parser=JACOCO, pattern=**/jacoco/jacoco.xml}], sourceCodeRetention=EVERY_BUILD, sourceDirectories=[{path=plugin/src/main/java}]}'))
  }

  @Test
  void test_buildPlugin_with_record_coverage_pit_default() throws Exception {
    def script = loadScript(scriptName)
    script.call(pit: [skip: false])
    printCallStack()

    assertTrue(assertMethodCall('recordCoverage'))
    assertDefaultRecordCoverageWithJaCoCo()

    assertTrue(assertMethodCallContainsPattern('recordCoverage', '{tools=[{parser=PIT, pattern=**/pit-reports/mutations.xml}], id=pit, name=Mutation Coverage, sourceCodeRetention=MODIFIED}'))
  }

  @Test
  void test_buildPlugin_with_record_coverage_pit_custom() throws Exception {
    def script = loadScript(scriptName)
    script.call(pit: [sourceCodeRetention: 'EVERY_BUILD', name: 'PIT', sourceDirectories: [[path: 'plugin/src/main/java']]])
    printCallStack()

    assertTrue(assertMethodCall('recordCoverage'))
    assertDefaultRecordCoverageWithJaCoCo()

    assertTrue(assertMethodCallContainsPattern('recordCoverage', '{tools=[{parser=PIT, pattern=**/pit-reports/mutations.xml}], id=pit, name=PIT, sourceCodeRetention=EVERY_BUILD, sourceDirectories=[{path=plugin/src/main/java}]}'))
  }

  private static List<String> findSonarMavenOptions(Infra infraMock) {
    List<String> options = infraMock.runMavenCalls.find { call ->
      call.any { it.toString().contains('sonar-maven-plugin') }
    }
    return options == null ? null : options.collect { it.toString() }
  }

  @Test
  void test_buildPlugin_without_sonar() throws Exception {
    def script = loadScript(scriptName)
    Infra infraMock = new Infra()
    binding.setProperty('infra', infraMock)
    script.call()
    printCallStack()

    assertNull(findSonarMavenOptions(infraMock))
    assertFalse(assertMethodCallContainsPattern('string', 'sonarcloud-token'))
    assertJobStatusSuccess()
  }

  @Test
  void test_buildPlugin_with_sonar_default_projectKey() throws Exception {
    def script = loadScript(scriptName)
    Infra infraMock = new Infra()
    binding.setProperty('infra', infraMock)
    // env.JOB_NAME = 'build/plugin/test' is set in setUp(), so the repo name is 'plugin'
    script.call(sonar: [:])
    printCallStack()

    List<String> sonarOptions = findSonarMavenOptions(infraMock)
    assertNotNull(sonarOptions)
    assertTrue(sonarOptions.contains('-Dsonar.projectKey=jenkinsci_plugin'))
  }

  @Test
  void test_buildPlugin_with_sonar_default_projectKey_uses_custom_organization() throws Exception {
    def script = loadScript(scriptName)
    Infra infraMock = new Infra()
    binding.setProperty('infra', infraMock)
    script.call(sonar: [organization: 'my-org'])
    printCallStack()

    List<String> sonarOptions = findSonarMavenOptions(infraMock)
    assertNotNull(sonarOptions)
    assertTrue(sonarOptions.contains('-Dsonar.projectKey=my-org_plugin'))
  }

  @Test
  void test_buildPlugin_with_sonar_missing_projectKey_and_unparseable_jobname_fails() throws Exception {
    def script = loadScript(scriptName)
    env.JOB_NAME = 'standalone-job'
    try {
      script.call(sonar: [:])
    } catch (ignored) {
      // intentionally left empty
    }
    printCallStack()

    assertTrue(assertMethodCallContainsPattern('error', 'sonar.projectKey'))
    assertJobStatusFailure()
  }

  @Test
  void test_buildPlugin_with_sonar_defaults() throws Exception {
    def script = loadScript(scriptName)
    Infra infraMock = new Infra()
    binding.setProperty('infra', infraMock)
    script.call(sonar: [projectKey: 'jenkinsci_my-plugin'])
    printCallStack()

    List<String> sonarOptions = findSonarMavenOptions(infraMock)
    assertNotNull(sonarOptions)
    assertTrue(sonarOptions.contains('-Dsonar.organization=jenkinsci'))
    assertTrue(sonarOptions.contains('-Dsonar.projectKey=jenkinsci_my-plugin'))
    assertFalse(sonarOptions.any { it.contains('sonar.qualitygate.wait') })
    assertTrue(sonarOptions.contains('-Dsonar.coverage.jacoco.xmlReportPaths=target/site/jacoco/jacoco.xml'))
    assertTrue(sonarOptions.contains('-Dsonar.scanner.skipJreProvisioning=true'))
    assertTrue(sonarOptions.any {
      it ==~ /org\.sonarsource\.scanner\.maven:sonar-maven-plugin:[0-9][^:]*:sonar/
    })
    assertTrue(assertMethodCallContainsPattern('string', 'sonarcloud-token'))
    assertTrue(assertMethodCallContainsPattern('catchError', 'buildResult=UNSTABLE'))
    assertFalse(assertMethodCallContainsPattern('sh', 'git fetch'))
  }

  @Test
  void test_buildPlugin_with_sonar_custom_organization() throws Exception {
    def script = loadScript(scriptName)
    Infra infraMock = new Infra()
    binding.setProperty('infra', infraMock)
    script.call(sonar: [projectKey: 'x', organization: 'my-org'])
    printCallStack()

    List<String> sonarOptions = findSonarMavenOptions(infraMock)
    assertNotNull(sonarOptions)
    assertTrue(sonarOptions.contains('-Dsonar.organization=my-org'))
    assertFalse(sonarOptions.any {
      it.contains('sonar.organization=jenkinsci')
    })
    assertTrue(assertMethodCallContainsPattern('string', 'sonarcloud-token'))
  }

  @Test
  void test_buildPlugin_with_sonar_qualityGateWait() throws Exception {
    def script = loadScript(scriptName)
    Infra infraMock = new Infra()
    binding.setProperty('infra', infraMock)
    script.call(sonar: [projectKey: 'x', qualityGateWait: true])
    printCallStack()

    List<String> sonarOptions = findSonarMavenOptions(infraMock)
    assertNotNull(sonarOptions)
    assertTrue(sonarOptions.contains('-Dsonar.qualitygate.wait=true'))
  }

  @Test
  void test_buildPlugin_with_sonar_on_pr() throws Exception {
    def script = loadScript(scriptName)
    Infra infraMock = new Infra()
    binding.setProperty('infra', infraMock)
    env.CHANGE_ID = '1234'
    env.CHANGE_BRANCH = 'feature/x'
    env.CHANGE_TARGET = 'master'
    script.call(sonar: [projectKey: 'x'])
    printCallStack()

    List<String> sonarOptions = findSonarMavenOptions(infraMock)
    assertNotNull(sonarOptions)
    // PR parameters are auto-detected by the scanner from CHANGE_* env vars, never interpolated into the command
    assertFalse(sonarOptions.any { it.contains('sonar.pullrequest') })
    assertFalse(sonarOptions.any { it.contains('feature/x') })
    // the target branch is fetched so the scanner can compute changed lines, with CHANGE_TARGET expanded by the shell
    assertTrue(assertMethodCallContainsPattern('sh', 'git fetch --no-tags --force origin "+refs/heads/${CHANGE_TARGET}:refs/remotes/origin/${CHANGE_TARGET}"'))
  }

  @Test
  void test_buildPlugin_with_configurations_and_incrementals() throws Exception {
    def script = loadScript(scriptName)
    // when running with incrementals
    helper.registerAllowedMethod('fileExists', [String.class], { s ->
      return s.equals('.mvn/extensions.xml') || s.equals('.mvn/maven.config') || s.equals('pom.xml')
    })
    helper.addReadFileMock('.mvn/extensions.xml', 'git-changelist-maven-extension')
    helper.addReadFileMock('.mvn/maven.config', '-Pmight-produce-incrementals')
    // and no jenkins version
    script.call(configurations: [['platform': 'linux', 'jdk': 8, 'jenkins': null]])
    printCallStack()
    // then it runs the fingerprint
    assertTrue(assertMethodCallContainsPattern('fingerprint', '**/*-rc*.*/*-rc*.*'))
  }

  @Test
  void test_buildPlugin_publishes_incrementals_when_the_attempt_is_retried() throws Exception {
    def script = loadScript(scriptName)
    // when running with incrementals
    mockIncrementals()
    // and retry() running the body again when it fails, like the real step does
    mockRetryRunningTheBodyAgain()
    // and the agent of the first attempt lost during the checkout
    Infra infraMock = new Infra(checkoutSCMFailures: 1)
    binding.setProperty('infra', infraMock)
    script.call(configurations: [['platform': 'windows', 'jdk': 21, 'jenkins': null]])
    printCallStack()
    // then the body ran twice
    assertEquals(2, countMethodCalls('node'))
    // then the retried attempt archives the incrementals, once
    assertEquals(1, countMethodCalls('fingerprint'))
    assertTrue(assertMethodCallContainsPattern('fingerprint', '**/*-rc*.*/*-rc*.*'))
    // then the incrementals are published
    assertTrue(infraMock.maybePublishIncrementalsCalled)
    assertJobStatusSuccess()
  }

  @Test
  void test_buildPlugin_archives_once_when_one_of_several_configurations_is_retried() throws Exception {
    def script = loadScript(scriptName)
    // when running with incrementals
    mockIncrementals()
    // and retry() running the body again when it fails, like the real step does
    mockRetryRunningTheBodyAgain()
    // and the agent of the first configuration's first attempt lost during the checkout
    Infra infraMock = new Infra(checkoutSCMFailures: 1)
    binding.setProperty('infra', infraMock)
    script.call(configurations: [
      ['platform': 'windows', 'jdk': 21, 'jenkins': null],
      ['platform': 'linux', 'jdk': 21, 'jenkins': null],
    ])
    printCallStack()
    // then the first configuration ran twice and the second once
    assertEquals(3, countMethodCalls('node'))
    // then the incrementals are still archived only once
    assertEquals(1, countMethodCalls('fingerprint'))
    assertEquals(1, countMethodCalls('archiveArtifacts'))
    // then the incrementals are published
    assertTrue(infraMock.maybePublishIncrementalsCalled)
    assertJobStatusSuccess()
  }

  @Test
  void test_buildPlugin_consuming_incrementals() throws Exception {
    def script = loadScript(scriptName)
    // when the repository has a consume-incrementals file
    helper.registerAllowedMethod('fileExists', [String.class], { s ->
      return s.equals('consume-incrementals') || s.equals('pom.xml')
    })
    script.call([:])
    printCallStack()
    // then Incremental dependencies are not forbidden
    assertFalse(assertMethodCallContainsPattern('echo', 'Forbidding use of Incremental dependencies'))
    // then it publishes a check explaining why the build is unstable
    assertTrue(assertMethodCallContainsPattern('publishChecks', 'name=consume-incrementals'))
    assertTrue(assertMethodCallContainsPattern('publishChecks', 'conclusion=FAILURE'))
    assertTrue(assertMethodCallContainsPattern('publishChecks', 'remove the `consume-incrementals` file'))
    // then it marks the build unstable in a stage of its own, so that the stage shows why
    def stageCall = helper.callStack.find { call ->
      call.methodName == 'stage' && call.argsToString().contains('Consumed incrementals')
    }
    assertNotNull(stageCall)
    def unstableCall = helper.callStack.find { call ->
      call.methodName == 'unstable'
    }
    assertNotNull(unstableCall)
    assertTrue(unstableCall.argsToString().contains('This build consumed Incremental dependencies'))
    assertTrue(helper.callStack.indexOf(unstableCall) > helper.callStack.indexOf(stageCall))
    assertTrue(unstableCall.stackDepth> stageCall.stackDepth)
    assertJobStatusUnstable()
  }

  private void mockIncrementals() {
    helper.registerAllowedMethod('fileExists', [String.class], { s ->
      return s.equals('.mvn/extensions.xml') || s.equals('.mvn/maven.config') || s.equals('pom.xml')
    })
    helper.addReadFileMock('.mvn/extensions.xml', 'git-changelist-maven-extension')
    helper.addReadFileMock('.mvn/maven.config', '-Pmight-produce-incrementals')
  }

  private void mockRetryRunningTheBodyAgain() {
    helper.registerAllowedMethod('retry', [Map.class, Closure.class], { m, body ->
      int attempt = 0
      while (true) {
        attempt++
        try {
          return body()
        } catch (e) {
          if (attempt >= m.count) {
            throw e
          }
        }
      }
    })
  }

  private int countMethodCalls(String methodName) {
    return helper.callStack.findAll { call ->
      call.methodName == methodName
    }.size()
  }
}
