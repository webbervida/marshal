# Marshal. Every claim is a command. Targets that need Docker or model access say so.
SHELL := /bin/sh
# A prebuilt jar ships in dist/ so the offline targets work from a fresh clone; a local build takes precedence.
JAR   := $(firstword $(wildcard orchestrator/target/marshal.jar) dist/marshal.jar)
DBENV := MARSHAL_DB=$${MARSHAL_DB:-jdbc:postgresql://localhost:55440/marshal} MARSHAL_DB_USER=$${MARSHAL_DB_USER:-marshal} MARSHAL_DB_PASSWORD=$${MARSHAL_DB_PASSWORD:-marshal}
REC   ?= recordings/scenario-a
# Use a Java 21+ even when an older java comes first on PATH (tools/java-path.sh says plainly if there is none).
JAVA_BIN := $(shell ./tools/java-path.sh 2>/dev/null)
ifneq ($(JAVA_BIN),)
export PATH := $(JAVA_BIN):$(PATH)
endif

.PHONY: java21 signing help build test sandbox db demo demo-ci chaos run-a status verify evidence metrics lineage clean-sandboxes

help:            ## list targets
	@grep -E '^[a-z-]+:.*##' $(MAKEFILE_LIST) | sed 's/:.*## /\t/'

java21:
	@./tools/java-path.sh >/dev/null

signing: java21
	@command -v ssh-keygen >/dev/null || { echo "The demo signs approvals with ssh-keygen (OpenSSH), which is not installed here."; \
	  echo "Install OpenSSH (for example: sudo apt install openssh-client), or run the demo with no installs:"; \
	  echo "  Docker:     docker run --rm -it -v \"\$$PWD\":/workspaces/marshal -w /workspaces/marshal mcr.microsoft.com/devcontainers/java:21 make demo"; \
	  echo "  Codespaces: the 'Open in GitHub Codespaces' link in README.md"; exit 1; }

build:           ## build the orchestrator (JDK 21 in a container; needs Docker)
	cd orchestrator && ../tools/mvn -B -q -DskipTests package

test:            ## run all orchestrator tests (needs Docker; Postgres tests use marshal_test)
	cd orchestrator && ../tools/mvn -B -q test

sandbox:         ## build the hardened sandbox image (JDK 21 + Maven + Postgres, offline .m2)
	./sandbox/build.sh

db:              ## start the local Postgres that holds the event log
	docker start marshal-db 2>/dev/null || docker run -d --name marshal-db --restart unless-stopped \
	  -e POSTGRES_USER=marshal -e POSTGRES_PASSWORD=marshal -e POSTGRES_DB=marshal \
	  -v marshal-db:/var/lib/postgresql/data -p 127.0.0.1:55440:5432 postgres:17

demo: signing $(JAR)     ## replay a recorded run; YOU approve/reject at each human gate (Java 21 + ssh-keygen only)
	java -jar $(JAR) demo --recording $(REC)

demo-ci: signing $(JAR)  ## same replay, auto-approved (smoke test; signatures still real)
	java -jar $(JAR) demo --recording $(REC) --yes --speed 1000

chaos: java21 $(JAR)    ## the chaos matrix against the real orchestrator (in memory; add ARGS=--db to record)
	java -jar $(JAR) chaos $(ARGS)

run-a:           ## LIVE Scenario A with the scripted CI approver (needs Docker, Claude Code, model access)
	./tools/run-a.sh

status: java21         ## make status RUN=<id>
	$(DBENV) java -jar $(JAR) status --run $(RUN)

verify: java21         ## make verify RUN=<id>: recompute the hash chain and check external anchors
	$(DBENV) MARSHAL_ANCHOR_SIGNERS=$${MARSHAL_ANCHOR_SIGNERS:-runs/$(RUN)/ci-keys/git_allowed_signers} \
	  MARSHAL_TSA_CA=$${MARSHAL_TSA_CA:-evidence/scenario-a/a-trial-4-verification-bundle/tsa/tsa-ca.pem} \
	  java -jar $(JAR) verify --run $(RUN) --anchors \
	  || { echo; echo "If the connection was refused: make verify reads the event-log database (make db, then RUN=<id>). Without it,"; \
	       echo "verify the anchors offline: evidence/scenario-a/a-trial-4-verification-bundle/VERIFY.txt"; exit 1; }

metrics: java21        ## make metrics RUN=<id>
	$(DBENV) java -jar $(JAR) metrics --run $(RUN)

lineage: java21        ## make lineage RUN=<id> REQ=REQ-001: one requirement traced to tasks, commits, tests, gates, approvals
	$(DBENV) java -jar $(JAR) lineage --run $(RUN) --req $(REQ)

evidence: java21       ## make evidence RUN=<id>: one self-contained offline HTML file
	$(DBENV) java -jar $(JAR) evidence --run $(RUN) --out runs/$(RUN)/evidence.html

clean-sandboxes: ## remove leftover sandbox containers
	docker ps -a --format '{{.Names}}' | grep '^marshal-' | grep -v '^marshal-db$$' | xargs -r docker rm -f

orchestrator/target/marshal.jar:
	$(MAKE) build
