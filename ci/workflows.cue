// CI workflows for natigen-windows-kotlin. Edit this file, then run ci/generate.sh; the YAML is generated.
package ci

names: "ci"

_checkout: {uses: "actions/checkout@v4", with: "persist-credentials": false}
_mise: {uses: "jdx/mise-action@v2", with: {install_args: "cue"}}

workflows: ci: {
	name: "CI"
	on: {
		pull_request: {}
		workflow_dispatch: {}
	}
	permissions: contents: "read"
	concurrency: {
		group:                "ci-${{ github.ref }}"
		"cancel-in-progress": true
	}
	jobs: {
		workflows: {
			name:      "Generated workflows are up to date"
			"runs-on": "ubuntu-24.04"
			steps: [
				_checkout,
				_mise,
				{name: "Regenerate", run: "ci/generate.sh"},
				{name: "Check for drift", run: "git diff --exit-code .github/workflows"},
			]
		}
		tools: {
			name:      "Inventory and generator tools"
			"runs-on": "ubuntu-24.04"
			steps: [
				_checkout,
				{name: "Unit tests", run: "python3 -m unittest discover -s tools -p 'test_*.py' -v"},
			]
		}
	}
}
