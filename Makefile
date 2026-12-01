SHELL := /bin/bash
.DEFAULT_GOAL := verify
JAVA_HOME_OVERRIDE ?= $(shell dirname "$$(dirname "$$(readlink -f "$$(command -v javac)")")")
MVN := JAVA_HOME="$(JAVA_HOME_OVERRIDE)" mvn

.PHONY: test coverage verify clean

test:
	@$(MVN) test

coverage:
	@$(MVN) verify
	@echo "Coverage report: target/site/jacoco/index.html"

verify:
	@$(MVN) clean verify

clean:
	@$(MVN) clean
