// Google's public copy of Maven Central, because Maven Central limits this container's shared address
val mirror = "https://maven-central.storage-download.googleapis.com/maven2/"
fun RepositoryHandler.useMirror() = configureEach {
    if (this is MavenArtifactRepository && url.toString().contains("repo.maven.apache.org")) setUrl(mirror)
}
beforeSettings {
    pluginManagement.repositories.useMirror()
    dependencyResolutionManagement.repositories.useMirror()
}
