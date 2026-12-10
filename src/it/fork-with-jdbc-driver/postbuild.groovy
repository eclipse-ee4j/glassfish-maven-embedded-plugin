
/*
    Copyright (c) 2026 Contributors to Eclipse Foundation.
    SPDX-License-Identifier: EPL-2.0 OR GPL-2.0 WITH Classpath-exception-2.0
*/

evaluate(new File(glassfishBuildScriptsDirectory, 'verify-http-check.groovy'))

String buildLog = new File(basedir, 'build.log').text

assert buildLog =~ /(?m)^ClassPath Element: .*h2-2\.3\.232\.jar$/:
        'Expected H2 dependency in the forked GlassFish JVM classpath'

assert buildLog =~ /INFO: Ran command \[create-jdbc-connection-pool .*Exit Code \[SUCCESS\]/:
        'Expected successful JDBC connection pool creation'

true
