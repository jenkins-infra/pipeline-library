package mock

/**
 * Mock Infra step
 */
class Infra implements Serializable {

  private boolean trustedCi
  private boolean releaseCi
  private boolean infraCi
  private boolean certCi
  private boolean ci
  private boolean buildError
  private String dockerRegistryNamespace
  private final String buildWebsiteAgentLabel = 'website-agent'

  String deployedFolder
  boolean releaseToNpmCalled = false
  boolean maybePublishIncrementalsCalled = false
  // Number of checkoutSCM() calls that fail, e.g. to simulate an agent lost during the checkout
  int checkoutSCMFailures = 0
  boolean maybeWebsitePreBuildCommandCalled = false

  List<List<String>> runMavenCalls = []

  public void checkoutSCM(String repo = null) {
    if (checkoutSCMFailures> 0) {
      checkoutSCMFailures--
      throw new RuntimeException('agent lost')
    }
  }

  public Object withArtifactCachingProxy(Boolean useArtifactCachingProxy, Closure body) {
    if (buildError) {
      throw new RuntimeException('build error')
    } else {
      return body
    }
  }

  public Object runMaven(List<String> options, String jdk = null, List<String> extraEnv = null, Boolean addToolEnv = null, Boolean useArtifactCachingProxy = true) {
    runMavenCalls << options
    def command = "mvn ${options.join(' ')}"
    return runWithMaven(command, jdk, extraEnv, addToolEnv)
  }

  public Object runWithMaven(String command, String jdk = null, List<String> extraEnv = null, Boolean addToolEnv = null) {
    return runWithJava(command, jdk, extraEnv, addToolEnv)
  }

  public Object runWithJava(String command, String jdk = null, List<String> extraEnv = null, Boolean addToolEnv = null) {
    if (buildError) {
      throw new RuntimeException('build error')
    } else {
      return command
    }
  }

  String gradleCommand(List<String> gradleOptions) {
    return "gradlew ${gradleOptions.join(' ')}"
  }

  public boolean isTrustedCiController() {
    return trustedCi
  }

  public boolean isReleaseCiController() {
    return releaseCi
  }

  public boolean isInfraCiController() {
    return infraCi
  }

  public boolean isCertCiController() {
    return certCi
  }

  public boolean isCiController() {
    return ci
  }

  public String getDockerRegistryNamespace() {
    return dockerRegistryNamespace
  }

  public void maybePublishIncrementals() {
    maybePublishIncrementalsCalled = true
  }

  void publishDeprecationCheck(String deprecationSummary, String deprecationMessage) { }

  String getBuildAgentLabel(Map params) {
    return "${params.platform}-${params.jdk}-${params.useContainerAgent.toString()}"
  }

  Object withFileShareServicePrincipal(Map options, Closure body) {
    body()
    return
  }

  Object withContainerRegistry(String containerRegistry = '', Closure body) {
    body()
    return
  }

  String getBuildWebsiteAgentLabel(Integer spotRetryCounter) {
    return "${buildWebsiteAgentLabel}-${spotRetryCounter}"
  }

  void deployWebsite(String deployFolder = '') {
    deployedFolder = deployFolder
  }

  void releaseToNpm() {
    releaseToNpmCalled = true
  }

  void maybeWebsitePreBuildCommand() {
    maybeWebsitePreBuildCommandCalled = true
  }
}
