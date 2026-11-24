# Security policy

## Reporting a vulnerability

Report a vulnerability privately by email to support@otherlode.dev, or
through GitHub's private vulnerability reporting:

https://github.com/otherlodehq/otherlode-agent/security/advisories/new

Do not open a public issue, pull request or discussion about it.

Include:

- the affected version, or the commit if you built from source;
- steps to reproduce, with a minimal setup where you can;
- the impact: what an attacker can do, and under which conditions.

## Scope

The agent runs inside your JVM, attached with `-javaagent`. It rewrites
classes as they load and pushes probe data to a collector. A problem in the
agent jar, its instrumentation or its export is in scope.

The `testkit` module is an embedded collector for your own tests. Add it
as a test-scope dependency only, and never ship it in production. It
is in scope. We rate a problem in it lower, since it runs only in tests.

Problems in the collector belong in the
[otherlode-collector](https://github.com/otherlodehq/otherlode-collector) repository.
Report problems in the hosted Otherlode service by email to
support@otherlode.dev.

## Supported versions

Fixes land on `master` and go into the next release. Only the latest
release gets fixes.

## What to expect

You will get an acknowledgement of your report. After that you will get a
fix, or a reply that explains why no change is needed.
