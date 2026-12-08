# Marshal sandbox image: JDK 21 + Maven + Postgres 17, with a pre-warmed local Maven repository.
# Runs with --network none, --cap-drop ALL, read-only root, tmpfs workspace + PGDATA, non-root user.
# The .m2 is warmed by a REAL full build of the seeded scaffold (verify + PIT + SBOM), so every
# dependency and plugin the agents may use is present offline. A new dependency means an approval
# (CHG-02) and a rebuild of this image.
# Base pinned by digest (postgres:17-trixie as of 2026-12-03). apt packages float, so the built
# image digest, not this file, is the reproducibility pin; every run records it.
FROM postgres:17-trixie@sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9

RUN apt-get update \
 && apt-get install -y --no-install-recommends openjdk-21-jdk-headless maven git ca-certificates \
 && rm -rf /var/lib/apt/lists/*

RUN useradd -m -u 10001 agent
ENV MAVEN_OPTS="-Xmx1g" \
    JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
    PGDATA=/pgdata \
    DB_URL=jdbc:postgresql://localhost:5432/shortlink \
    DB_USER=shortlink \
    DB_PASSWORD=shortlink

COPY --chown=agent:agent warm/ /home/agent/warm/
COPY sandbox-entry.sh /usr/local/bin/sandbox-entry
COPY pg-up.sh /usr/local/bin/pg-up
RUN chmod 755 /usr/local/bin/sandbox-entry /usr/local/bin/pg-up

USER agent
WORKDIR /home/agent/warm
# Warm build: start a throwaway Postgres, run the full scaffold build, keep only ~/.m2.
RUN mkdir -p /tmp/pgwarm && PGDATA=/tmp/pgwarm pg-up \
 && mvn -B -ntp verify org.pitest:pitest-maven:mutationCoverage org.cyclonedx:cyclonedx-maven-plugin:makeAggregateBom \
 && mvn -B -ntp dependency:go-offline \
 && mvn -B -ntp -o -q verify \
 && cd /home/agent && rm -rf /home/agent/warm /tmp/pgwarm

WORKDIR /workspace
ENTRYPOINT ["/usr/local/bin/sandbox-entry"]
