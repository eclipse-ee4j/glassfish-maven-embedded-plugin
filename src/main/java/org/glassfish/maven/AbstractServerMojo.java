/*
 * Copyright (c) 2023, 2026 Contributors to the Eclipse Foundation.
 * Copyright (c) 2010, 2018 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0, which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * This Source Code may also be made available under the following Secondary
 * Licenses when the conditions for such availability set forth in the
 * Eclipse Public License v. 2.0 are satisfied: GNU General Public License,
 * version 2 with the GNU Classpath Exception, which is available at
 * https://www.gnu.org/software/classpath/license.html.
 *
 * SPDX-License-Identifier: EPL-2.0 OR GPL-2.0 WITH Classpath-exception-2.0
 */

package org.glassfish.maven;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;

import javax.inject.Inject;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.factory.ArtifactFactory;
import org.apache.maven.artifact.metadata.ArtifactMetadataSource;
import org.apache.maven.artifact.metadata.ResolutionGroup;
import org.apache.maven.artifact.repository.ArtifactRepository;
import org.apache.maven.artifact.resolver.ArtifactResolver;
import org.apache.maven.model.Dependency;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.apache.maven.project.MavenProjectBuilder;

/**
 * @author bhavanishankar@dev.java.net
 */
public abstract class AbstractServerMojo extends AbstractMojo {

    // Only PluginUtil has access to org.glassfish.simpleglassfishapi.Constants
    // Hence declare the param names here.
    public final static String PLATFORM_KEY = "GlassFish_Platform";
    public final static String INSTANCE_ROOT_PROP_NAME = "com.sun.aas.instanceRoot";
    public static final String INSTALL_ROOT_PROP_NAME = "com.sun.aas.installRoot";
    public static final String CONFIG_FILE_URI_PROP_NAME = "org.glassfish.embeddable.configFileURI";
    private static final String NETWORK_LISTENER_KEY = "embedded-glassfish-config." +
            "server.network-config.network-listeners.network-listener.%s";

    public static String thisArtifactId = "org.glassfish.embedded:embedded-glassfish-maven-plugin";

    private static String SHELL_JAR = "lib/embedded/glassfish-embedded-static-shell.jar";
    private static String FELIX_JAR = "osgi/felix/bin/felix.jar";

    private static final String EMBEDDED_GROUP_ID = "org.glassfish.main.extras";
    private static final String EMBEDDED_ALL = "glassfish-embedded-all";
    private static final String EMBEDDED_ARTIFACT_PREFIX = "glassfish-embedded-";

    private static final String GF_API_GROUP_ID = "org.glassfish.main.common";
    private static final String GF_API_ARTIFACT_ID = "simple-glassfish-api";
    private static final String DEFAULT_GF_VERSION = "8.0.0";
    private static String gfVersion;

    /*******************************************
     * Parameters supplied by configuration
     ******************************************/

    /**
     * Identifier of the Embedded GlassFish server.
     */
    @Parameter(property = "serverID", defaultValue = "maven")
    protected String serverID;

    /**
     * <b><i>Note : Using &lt;ports&gt; configuration is preferred over this configuration.</b></i>
     * <p/>
     * Specify the HTTP port number.
     * <p/>
     * For example:
     * &lt;port&gt;8080&lt;/port&gt;
     * <p/>
     * This setting is ignored when configFile option is used.
     * <p/>
     * If no ports and no port configuration is defined, the value of 8080 is used as a default. If you want to disable
     * all HTTP listeners, specify an empty &lt;ports&gt; configuration.
     */
    @Parameter(property = "port", defaultValue = "-1")
    protected int port;


    /**
     * Location of valid GlassFish installation.
     */
    @Parameter(property = "installRoot")
    protected String installRoot;

    /**
     * Location of valid GlassFish domain.
     */
    @Parameter(property = "instanceRoot")
    protected String instanceRoot;

    /**
     * Location of custom configuration file (i.e., location of custom domain.xml).
     */
    @Parameter(property = "configFile")
    protected String configFile;

    /**
     * Specify whether the custom configuration file or config/domain.xml at
     * the specified instance root is operated read only or not.
     */
    @Parameter(property = "configFileReadOnly", defaultValue = "true")
    protected Boolean configFileReadOnly;

    /**
     * Specify the port numbers for the network listeners.
     * <p/>
     * Built-in domain.xml has HTTP and HTTPS network listeners by names
     * http-listener and https-listener respectively.
     * That allows you to configure the ports like this:
     * <p/>
     * <pre>
     * &lt;ports&gt;
     *      &lt;http-listener&gt;8080&lt;/http-listener&gt;
     *      &lt;https-listener&gt;8181&lt;/https-listener&gt;
     * &lt;/ports&gt;
     * </pre>
     * <p/>
     * If you are using custom domain.xml, you can either configure the ports
     * directy in your domain.xml or configure using this configuration parameter by
     * correctly specifying port numbers for the the names of the network-listener element
     * of your domain.xml.
     *
     */
    @Parameter
    protected Map<String, String> ports;

    /**
     * Specify the set of properties required to bootstrap GlassFishRuntime.
     * For example:
     * <pre>
     * &lt;bootstrapProperties&gt;
     *      &lt;property>GlassFish_Platform=felix&lt;/property&gt;
     * &lt;/bootstrapProperties&gt;
     * </pre>
     */
    @Parameter
    protected List<String> bootstrapProperties;

    /**
     * Specify the location of the properties file which has the properties required to bootstrap GlassFishRuntime.
     * For example:
     * <p/>
     * &lt;bootstrapPropertiesFile&gt;bootstrap.properties&lt;/bootstrapPropertiesFile&gt;
     * <p/>
     * where bootstrap.properties is a file containing the bootstrap properties.
     */
    @Parameter
    protected File bootstrapPropertiesFile;

    /**
     * Specify the set of properties required to create a new Embedded GlassFish.
     * <p/>
     * For example:
     * <pre>
     * &lt;glassfishProperties&gt;
     *      &lt;property>embedded-glassfish-config.server.jms-service.jms-host.default_JMS_host.port=17676&lt;/property&gt;
     * &lt;/glassfishProperties&gt;
     * </pre>
     */
    @Parameter
    protected List<String> glassfishProperties;

    /**
     * Specify the location of the properties file which has the properties required to create a new GlassFish.
     * For example:
     * <p/>
     * &lt;glassfishPropertiesFile&gt;glassfish.properties&lt;/glassfishPropertiesFile&gt;
     * <p/>
     * where glassfish.properties is a file containing the GlassFish properties.
     */
    @Parameter
    protected File glassfishPropertiesFile;

    /**
     * Specify the system properties.
     * For example:
     * <pre>
     * &lt;systemProperties&gt;
     *      &lt;property&gt;com.sun.aas.imqLib=${env.S1AS_HOME}/../mq/lib&lt;/property&gt;
     *      &lt;property&gt;com.sun.aas.imqBin=${env.S1AS_HOME}/../mq/bin&lt;/property&gt;
     * &lt;/systemProperties>
     * </pre>
     */
    @Parameter
    protected List<String> systemProperties;

    /**
     * Specify the location of the properties file which has the system properties.
     * <p/>
     * For example:
     * &lt;systemPropertiesFile&gt;/tmp/system.properties&lt;/systemPropertiesFile&gt;
     */
    @Parameter
    protected File systemPropertiesFile;

    /**
     * Specify whether the temporary file system created by Embedded GlassFish
     * should be deleted when Maven exits.
     * <p/>
     * Embedded GlassFish creates the temporary
     * file system under java.io.tmpdir unless a different directory is specified with
     * glassfish.embedded.tmpdir system property.
     */
    @Parameter(property = "autoDelete", defaultValue = "true")
    protected Boolean autoDelete;

    /**
     * @deprecated This is a deprecated and unused configuration. Likely to be removed in the next version of the plugin.
     */
    @Parameter(property = "containerType", defaultValue = "all")
    @Deprecated
    protected String containerType;

    /**
     * Version of Embedded GlassFish to download if Embedded GlassFish dependency is not provided
     */
    @Parameter(property = "glassfish.version", alias = "glassfish.version")
    protected String glassfishVersion;

    /**
     * Additional JVM arguments to pass when launching GlassFish in a forked JVM.
     * <p/>
     * For example:
     * <pre>
     * &lt;vmArgs&gt;
     *      &lt;vmArg&gt;-Xmx512m&lt;/vmArg&gt;
     *      &lt;vmArg&gt;-Dmy.property=value&lt;/vmArg&gt;
     * &lt;/vmArgs&gt;
     * </pre>
     */
    @Parameter
    protected List<String> vmArgs;

    /**
     * Additional JVM arguments to pass when launching GlassFish in a forked JVM,
     * as a space-separated string. Intended for command-line use.
     * Arguments specified here are merged with those in {@code vmArgs}.
     * <p/>
     * For example:
     * <pre>
     * mvn embedded-glassfish:start -Dglassfish.vm.args="-Xmx512m -Dmy.property=value"
     * </pre>
     */
    @Parameter(property = "glassfish.vm.args")
    protected String vmArgsProperty;

    /*===============================================
     * End of parameters supplied by configuration
     ***********************************************/

    /***************************************
     * Dependencies injected by Maven
     ***************************************/

    /**
     * This is automatically injected by the Maven framework.
     */
    @Parameter(property = "localRepository", required = true)
    protected ArtifactRepository localRepository;

    /**
     * The remote repositories where artifacts are located.
     * This is automatically injected by the Maven framework.
     */
    @Parameter(property = "project.remoteArtifactRepositories")
    protected List<ArtifactRepository> remoteRepositories;

    /**
     * The maven project.
     */
    @Parameter(property = "project", required = true, readonly = true)
    protected MavenProject project;

    /**
     * This is automatically injected by the Maven framework.
     */
    @Parameter(defaultValue = "${plugin.artifacts}")
    private List<Artifact> artifacts; // pluginDependencies

    @Inject
    protected MavenProjectBuilder projectBuilder;

    @Inject
    protected ArtifactResolver resolver;

    /**
     * Used to construct artifacts for deletion/resolution...
     */
    @Inject
    protected ArtifactFactory factory;

    @Inject
    private ArtifactMetadataSource artifactMetadataSource;

    /*=======================================
     * End of dependencies injected by Maven
     ***************************************/

    // HashMap with Key=serverId, Value=Bootstrap ClassLoader
    protected static HashMap<String, ClassLoader> classLoaders = new HashMap();
    private static ClassLoader classLoader;

    // Forked GlassFish process state — shared across all goals within a single build
    private static Process forkedProcess;
    private static BufferedWriter forkedWriter;
    private static BufferedReader forkedReader;
    private static volatile CountDownLatch commandLatch;

    @Override
    public abstract void execute() throws MojoExecutionException, MojoFailureException;

    protected ClassLoader getClassLoader() throws MojoExecutionException {
/*
        URLClassLoader classLoader = classLoaders.get(serverID);
        if (classLoader != null) {
            printClassPaths("Using Existing Bootstrap ClassLoader. ServerId = " + serverID +
                    ", ClassPaths = ", classLoader);
            return classLoader;
        }
        try {
            classLoader = hasGlassFishInstallation() ? getInstalledGFClassLoader() : getUberGFClassLoader();
            classLoaders.put(serverID, classLoader);
            printClassPaths("Created New Bootstrap ClassLoader. ServerId = " + serverID
                    + ", ClassPaths = ", classLoader);
            return classLoader;
        } catch (Exception ex) {
            throw new MojoExecutionException(ex.getMessage(), ex);
        }
*/
        try {
            if (classLoader != null) {
                return classLoader;
            } else {
                classLoader = hasGlassFishInstallation() ? getInstalledGFClassLoader() : getUberGFClassLoader();
                printClassPaths("Created New Bootstrap ClassLoader. ServerId = " + serverID
                        + ", ClassPaths = ", classLoader);
            }
            return classLoader;
        } catch (Exception ex) {
            throw new MojoExecutionException(ex.getMessage(), ex);
        }
    }

    protected void cleanupClassLoader(String serverId) {
        ClassLoader cl = classLoaders.remove(serverID);
        if (cl != null) {
            System.out.println("Cleaned up ClassLoader for ServerID " + serverID);
        }
    }

    private void printClassPaths(String msg, ClassLoader classLoader) {
        ClassLoader cl = classLoader;
        while (cl != null && cl instanceof URLClassLoader) {
            printClassPaths(msg, ((URLClassLoader) cl).getURLs());
            cl = cl.getParent();
        }
    }

    private void printClassPaths(String msg, URL... urls) {
        System.out.println(msg);
        for (URL u : urls) {
            System.out.println("ClassPath Element: " + u);
        }
    }

    // checks if the glassfish installation is present in the specified installRoot

    private boolean hasGlassFishInstallation() {
        return installRoot != null ? new File(installRoot, SHELL_JAR).exists()
                && new File(installRoot, FELIX_JAR).exists() : false;
    }

    private ClassLoader getInstalledGFClassLoader() throws Exception {
        File gfJar = new File(installRoot, SHELL_JAR);
        File felixJar = new File(installRoot, FELIX_JAR);
        URLClassLoader classLoader = new URLClassLoader(
                new URL[]{gfJar.toURI().toURL(), felixJar.toURI().toURL()}, getClass().getClassLoader());
        return classLoader;
    }

    private Artifact getUberFromSpecifiedDependency() {
        if (artifacts != null) {
            for (Artifact artifact : artifacts) {
                if (EMBEDDED_GROUP_ID.equals(artifact.getGroupId())) {
                    if (artifact.getArtifactId().startsWith(EMBEDDED_ARTIFACT_PREFIX)) {
                        return artifact;
                    }
                }
            }
        }
        return null;
    }

    private Dependency getDependencyManagementInfoForEmbeddedAll() {
        if (project.getDependencyManagement() != null) {
            for (Dependency dependency : project.getDependencyManagement().getDependencies()) {
                if (EMBEDDED_GROUP_ID.equals(dependency.getGroupId())) {
                    if (dependency.getArtifactId().equals(EMBEDDED_ALL)) {
                        return dependency;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Determines GlassFish version from Maven configuration:
     * <ol>
     * <li>If glassfishVersion parameter defined, return it</li>
     * <li>If Embedded All depenendy defined in dependency management, return its version</li>
     * <li>Returns the version of simple-glassfish-api as defined in plugin's pom - the version this plugin was built against</li>
     * </ol>
     *
     * @param gfMvnPlugin
     * @return Determined version of Embedded GlassFish All artifact
     * @throws Exception
     */
    private String getGlassfishVersion(Artifact gfMvnPlugin) throws Exception {
        if (glassfishVersion != null) {
            return glassfishVersion;
        }
        Dependency dependencyManagementInfo = getDependencyManagementInfoForEmbeddedAll();
        if (dependencyManagementInfo != null) {
            return dependencyManagementInfo.getVersion();
        }
        if (gfVersion != null) {
            return gfVersion;
        }
        ResolutionGroup resGroup = artifactMetadataSource.retrieve(
                gfMvnPlugin, localRepository, remoteRepositories);
        MavenProject pomProject = projectBuilder.buildFromRepository(resGroup.getPomArtifact(),
                remoteRepositories, localRepository);
        List<Dependency> dependencies = pomProject.getOriginalModel().getDependencies();
        for (Dependency dependency : dependencies) {
            if (GF_API_GROUP_ID.equals(dependency.getGroupId()) &&
                    GF_API_ARTIFACT_ID.equals(dependency.getArtifactId())) {
                gfVersion = dependency.getVersion();
            }
        }
        gfVersion = gfVersion != null ? gfVersion : DEFAULT_GF_VERSION;
        return gfVersion;
    }

    private ClassLoader getUberGFClassLoader() throws Exception {
        Artifact gfUber = getUberFromSpecifiedDependency();
        if (gfUber != null) {
            return getClass().getClassLoader();
        }
        return new URLClassLoader(
                new URL[]{resolveGlassFishArtifact().getFile().toURI().toURL()},
                getClass().getClassLoader());
    }

    /**
     * Resolves the GlassFish embedded-all artifact, either from a plugin dependency
     * already specified by the user, or by downloading the appropriate version.
     *
     * @return the resolved GlassFish embedded-all artifact
     */
    private Artifact resolveGlassFishArtifact() throws Exception {
        Artifact gfUber = getUberFromSpecifiedDependency();
        if (gfUber == null) {
            Artifact gfMvnPlugin = project.getPluginArtifactMap().get(thisArtifactId);
            String version = getGlassfishVersion(gfMvnPlugin);
            gfUber = factory.createArtifact(EMBEDDED_GROUP_ID, EMBEDDED_ALL, version, "compile", "jar");
            resolver.resolve(gfUber, remoteRepositories, localRepository);
        }
        return gfUber;
    }

    protected Properties getGlassFishProperties() {
        Properties props = new Properties();

        if (instanceRoot != null) {
            props.setProperty(INSTANCE_ROOT_PROP_NAME,
                    new File(instanceRoot).getAbsolutePath());
        }

        if (configFile != null) {
            try {
                URI configFileURI = URI.create(configFile);
                String scheme = configFileURI.getScheme();
                if (scheme == null || "file".equalsIgnoreCase(scheme)) {
                    props.setProperty(CONFIG_FILE_URI_PROP_NAME, new File(configFileURI).toURI().toString());
                } else {
                    // if it is a java.net.URI pointing to file: or jar: or http: then use it as is.
                    props.setProperty(CONFIG_FILE_URI_PROP_NAME, configFileURI.toString());
                }
            } catch (Exception ex) {
                // should never come here, but just in case...
                props.setProperty(CONFIG_FILE_URI_PROP_NAME, new File(configFile).toURI().toString());
            }
        }

        if (!configFileReadOnly) {
            props.setProperty("org.glassfish.embeddable.configFileReadOnly", "false");
        }

        if (ports == null && port == -1) {
            port = 8080;
        }
        if (port != -1 && configFile == null) {
            String httpListener = String.format(NETWORK_LISTENER_KEY, "http-listener");
            props.setProperty(httpListener + ".port", String.valueOf(port));
            props.setProperty(httpListener + ".enabled", "true");
        }

        if (ports != null) {
            for (String listenerName : ports.keySet()) {
                String portNumber = ports.get(listenerName);
                if (portNumber != null && portNumber.trim().length() > 0) {
                    String networkListener = String.format(NETWORK_LISTENER_KEY, listenerName);
                    props.setProperty(networkListener + ".port", portNumber);
                    props.setProperty(networkListener + ".enabled", "true");
                }
            }
        }

        if (!autoDelete) {
            props.setProperty("org.glassfish.embeddable.autoDelete", "false");
        }

        load(glassfishPropertiesFile, props);
        load(glassfishProperties, props);

        return props;
    }

    protected Properties getBootStrapProperties() {
        return getBootStrapProperties(isForkedMode() ? null : loadSystemProperties());
    }

    protected Properties getBootStrapProperties(Properties systemProps) {
        if (systemProps != null) {
            setSystemProperties(systemProps);
        }
        Properties props = new Properties();
        props.setProperty(PLATFORM_KEY, "Static");
        if (installRoot != null) {
            props.setProperty(INSTALL_ROOT_PROP_NAME, new File(installRoot).getAbsolutePath());
        }
        load(bootstrapPropertiesFile, props);
        load(bootstrapProperties, props);
        return props;
    }

    private void load(List<String> stringList, Properties p) {
        if (p == null || stringList == null) {
            return;
        }
        for (String prop : stringList) {
            try {
                p.load(new StringReader(prop));
            } catch (Exception ex) {
                System.err.println(ex);
            }
        }
    }

    private void load(File propertiesFile, Properties p) {
        if (propertiesFile == null || p == null) {
            return;
        }
        try (FileInputStream stream = new FileInputStream(propertiesFile)) {
            p.load(stream);
        } catch (Exception ex) {
            System.err.println(ex);
        }
    }

    private Properties loadSystemProperties() {
        Properties sysProps = new Properties();
        load(systemPropertiesFile, sysProps);
        load(systemProperties, sysProps);
        return sysProps;
    }

    private void setSystemProperties(Properties sysProps) {
        for (Object obj : sysProps.keySet()) {
            String key = (String) obj;
            String currentVal = System.getProperty(key);
            if (currentVal == null) {
                String value = sysProps.getProperty(key);
                if (value != null && value.trim().length() > 0) {
                    System.setProperty(key, value);
                    System.out.println("Set system property [" + key + " = " + value + "]");
                }
            }
        }
    }

//    private String getDefaultInstallRoot() {
//        Artifact gfMvnPlugin = (Artifact) project.getPluginArtifactMap().get(thisArtifactId);
//        String userDir = System.getProperty("user.home");
//        String fs = File.separator;
//        return new File(userDir, "." + gfMvnPlugin.getArtifactId() + fs +
//                gfMvnPlugin.getVersion()).getAbsolutePath();
//    }
//
//    private String getDefaultInstanceRoot(String installRoot) {
//        String fs = File.separator;
//        return new File(installRoot, "domains" + fs + "domain1").getAbsolutePath();
//    }

    /**
     * Returns the plugin's own jar file by scanning the {@code plugin.artifacts} list,
     * which contains resolved artifacts including the plugin itself.
     * This is more reliable than {@code getPluginArtifactMap()} which may return an
     * unresolved artifact with a null file during integration tests.
     */
    protected File getPluginJar() throws MojoExecutionException {
        Object pluginArtifactObj = project.getPluginArtifactMap().get(thisArtifactId);
        if (pluginArtifactObj instanceof Artifact) {
            Artifact pluginArtifact = (Artifact) pluginArtifactObj;
            if (pluginArtifact.getFile() != null) {
                return pluginArtifact.getFile();
            }
        }
        // Fallback: scan plugin.artifacts which contains resolved artifacts including the plugin itself
        if (artifacts != null) {
            for (Artifact artifact : artifacts) {
                if (thisArtifactId.equals(artifact.getGroupId() + ":" + artifact.getArtifactId())) {
                    File file = artifact.getFile();
                    if (file != null) {
                        return file;
                    }
                }
            }
        }
        throw new MojoExecutionException("Could not locate plugin jar");
    }

    /**
     * Resolves the GlassFish embedded-all jar file without creating a ClassLoader.
     * Used by the fork mode to assemble the child JVM classpath.
     *
     * @return the resolved GlassFish embedded-all jar file
     */
    protected File getGlassFishJar() throws Exception {
        return resolveGlassFishArtifact().getFile();
    }

    /**
     * Writes bootstrap and GlassFish properties to a temporary config file for the forked JVM.
     * Keys are prefixed with {@code bootstrap.} or {@code glassfish.prop.} to allow the runner
     * to separate them on load.
     *
     * @param bootstrapProps bootstrap properties
     * @param glassfishProps GlassFish properties
     * @return the written temp file
     */
    protected File writeForkedConfig(Properties bootstrapProps, Properties glassfishProps) throws Exception {
        Properties config = new Properties();
        config.setProperty(GlassFishForkedRunner.SECTION_SERVER_ID, serverID);
        for (String key : bootstrapProps.stringPropertyNames()) {
            config.setProperty(GlassFishForkedRunner.SECTION_BOOTSTRAP + key,
                    bootstrapProps.getProperty(key));
        }
        for (String key : glassfishProps.stringPropertyNames()) {
            config.setProperty(GlassFishForkedRunner.SECTION_GLASSFISH + key,
                    glassfishProps.getProperty(key));
        }
        File configFile = File.createTempFile("glassfish-maven-embedded-plugin-forked-", ".properties");
        configFile.deleteOnExit();
        try (FileOutputStream fos = new FileOutputStream(configFile)) {
            config.store(fos, "GlassFish forked runner config");
        }
        return configFile;
    }

    /**
     * Returns true if GlassFish was started in a forked JVM by the start goal.
     * Other goals use this to decide whether to communicate via stdin/stdout or in-process.
     */
    protected boolean isForkedMode() {
        return forkedWriter != null;
    }

    /**
     * Forks a new JVM running {@link GlassFishForkedRunner}, waits for the {@code READY} signal,
     * then stores the process and streams in static fields for use by subsequent goals.
     */
    protected void startForkedGlassFish() throws Exception {
        Properties sysProps = loadSystemProperties();
        Properties bootstrapProps = getBootStrapProperties(sysProps);
        Properties glassfishProps = getGlassFishProperties();

        File configFile = writeForkedConfig(bootstrapProps, glassfishProps);

        File gfJar = getGlassFishJar();
        File pluginJar = getPluginJar();

        List<String> classpathEntries = new ArrayList<>();
        classpathEntries.add(pluginJar.getAbsolutePath());
        classpathEntries.add(gfJar.getAbsolutePath());

        if (artifacts != null) {
            for (Artifact artifact : artifacts) {
                File artifactFile = artifact.getFile();

                if (artifactFile != null
                        && artifactFile.isFile()
                        && !artifactFile.equals(pluginJar)
                        && !artifactFile.equals(gfJar)) {
                    classpathEntries.add(artifactFile.getAbsolutePath());
                }
            }
        }

        String classpath = String.join(File.pathSeparator, classpathEntries);

        String javaExecutable = ProcessHandle.current().info().command()
                .orElseGet(() -> System.getProperty("java.home") + File.separator + "bin"
                        + File.separator + "java");

        printClassPaths(
                "Launching GlassFish in a separate JVM, with the following ClassPath = ",
                classpathEntries.stream()
                        .map(path -> {
                            try {
                                return new File(path).toURI().toURL();
                            } catch (Exception e) {
                                throw new IllegalStateException(e);
                            }
                        })
                        .toArray(URL[]::new));

        List<String> command = new ArrayList<>();
        command.add(javaExecutable);
        addArgumentsFromConfig(command);
        command.add("--add-opens=java.base/java.io=ALL-UNNAMED");
        command.add("--add-opens=java.base/java.lang=ALL-UNNAMED");
        command.add("--add-opens=java.base/java.util=ALL-UNNAMED");
        command.add("--add-opens=java.base/sun.nio.fs=ALL-UNNAMED");
        command.add("--add-opens=java.base/sun.net.www.protocol.jrt=ALL-UNNAMED");
        command.add("--add-opens=java.naming/javax.naming.spi=ALL-UNNAMED");
        command.add("--add-opens=java.rmi/sun.rmi.transport=ALL-UNNAMED");
        command.add("--add-opens=jdk.management/com.sun.management.internal=ALL-UNNAMED");
        command.add("--add-exports=java.naming/com.sun.jndi.ldap=ALL-UNNAMED");
        command.add("--add-exports=java.base/jdk.internal.vm.annotation=ALL-UNNAMED");
        command.add("--add-opens=java.base/jdk.internal.vm.annotation=ALL-UNNAMED");
        command.add("--add-exports=java.base/jdk.internal.loader=ALL-UNNAMED");
        command.add("-cp");
        command.add(classpath);
        command.add(GlassFishForkedRunner.class.getName());
        command.add(configFile.getAbsolutePath());

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        forkedProcess = pb.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (forkedProcess != null && forkedProcess.isAlive()) {
                forkedProcess.destroyForcibly();
            }
        }, "glassfish-forked-process-cleanup"));

        forkedReader = new BufferedReader(new InputStreamReader(forkedProcess.getInputStream()));

        // Wait for READY signal, printing all lines until then (but not the READY line itself)
        String line;
        while ((line = forkedReader.readLine()) != null) {
            if (GlassFishForkedRunner.RESP_READY.equals(line.trim())) {
                break;
            }
            System.out.println(line);
        }
        if (!forkedProcess.isAlive()) {
            throw new Exception("Forked GlassFish process ended before sending READY");
        }

        // Pump remaining output in background; counts down commandLatch on OK_*/ERROR_* lines
        Thread pumpThread = new Thread(() -> {
            try {
                String pumpLine;
                while ((pumpLine = forkedReader.readLine()) != null) {
                    if (pumpLine.startsWith(GlassFishForkedRunner.RESP_OK)
                            || pumpLine.startsWith(GlassFishForkedRunner.RESP_ERROR)) {
                        CountDownLatch latch = commandLatch;
                        if (latch != null) {
                            latch.countDown();
                        }
                    } else {
                        System.out.println(pumpLine);
                        System.out.flush();
                    }
                }
            } catch (Exception ignored) {
            }
        }, "glassfish-stdout-pump");
        pumpThread.setDaemon(true);
        pumpThread.start();

        forkedWriter = new BufferedWriter(new OutputStreamWriter(forkedProcess.getOutputStream()));
    }

    private void addArgumentsFromConfig(List<String> command) {
        if (vmArgs != null) {
            command.addAll(vmArgs);
        }
        if (vmArgsProperty != null && !vmArgsProperty.trim().isEmpty()) {
            for (String arg : vmArgsProperty.trim().split("\\s+")) {
                command.add(arg);
            }
        }
        loadSystemProperties().forEach((k, v) -> command.add("-D" + k + '=' + v));
    }

    /**
     * Sends a command to the forked GlassFish process via stdin and waits for completion.
     * Blocks until the pump thread receives an {@code OK_*} or {@code ERROR_*} response line.
     */
    protected void sendForkedCommand(String command) throws Exception {
        commandLatch = new CountDownLatch(1);
        forkedWriter.write(command);
        forkedWriter.newLine();
        forkedWriter.flush();
        commandLatch.await();
        commandLatch = null;
    }

    /**
     * Sends STOP to the forked GlassFish process and waits for it to exit,
     * then clears the static forked state.
     */
    protected void stopForkedGlassFish() throws Exception {
        sendForkedCommand(GlassFishForkedRunner.CMD_STOP);
        forkedProcess.waitFor();
        forkedProcess = null;
        forkedWriter = null;
        forkedReader = null;
    }

    public void startGlassFish(String serverId, ClassLoader cl) throws Exception {
        Class<?> clazz = cl.loadClass(PluginUtil.class.getName());
        Method m = clazz.getMethod("startGlassFish",
            new Class[] {String.class, ClassLoader.class, Properties.class, Properties.class});
        m.invoke(null, new Object[] {serverId, cl, getBootStrapProperties(), getGlassFishProperties()});
    }

    public void stopGlassFish(String serverId, ClassLoader cl) throws Exception {
        Class<?> clazz = cl.loadClass(PluginUtil.class.getName());
        Method m = clazz.getMethod("stopGlassFish", new Class[] {String.class});
        m.invoke(null, new Object[]{serverId});
    }

}
