// CI workflows for natigen-windows-kotlin. Edit this file, then run ci/generate.sh; the YAML is generated.
package ci

names: "ci"

_checkout: {uses: "actions/checkout@v4", with: "persist-credentials": false}
_mise:     {uses: "jdx/mise-action@v2", with: {install_args: "cue"}}

// natigen-kotlin revision whose Windows target generates the definitions (natigen-kotlin#9).
_natigenKotlinRef: "bc85eb87e162cdfcb2d33fae6b01605c093330f1"
_llvmMajor:        "18"
_kotlinVersion:    "2.5.0"
_natigenKotlin:    "$PWD/natigen-kotlin/cli/build/bin/linuxX64/releaseExecutable/natigen.kexe"
_sampleExe:        "sample/build/bin/mingwX64/releaseExecutable/sample.exe"
_integrationExe:   "integration/build/bin/mingwX64/releaseExecutable/integration.exe"

workflows: ci: {
	name: "CI"
	on: {
		pull_request:      {}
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
		native: {
			name:      "Generate, cinterop and link mingwX64"
			"runs-on": "ubuntu-24.04"
			env: {
				LLVM_INCLUDE_DIR: "/usr/lib/llvm-\(_llvmMajor)/include"
				LIBCLANG_PATH:    "/usr/lib/llvm-\(_llvmMajor)/lib"
				LD_LIBRARY_PATH:  "/usr/lib/llvm-\(_llvmMajor)/lib"
			}
			steps: [
				_checkout,
				{
					uses: "actions/checkout@v4"
					with: {
						repository:            "natigen/natigen-kotlin"
						ref:                   _natigenKotlinRef
						path:                  "natigen-kotlin"
						"persist-credentials": false
					}
				},
				{name: "Install libclang and llvm-objdump \(_llvmMajor)", run: "sudo apt-get update && sudo apt-get install -y --no-install-recommends libclang-\(_llvmMajor)-dev llvm-\(_llvmMajor)"},
				{uses: "jdx/mise-action@v2"},
				{name: "Build natigen-kotlin", run: "cd natigen-kotlin && mise trust && mise install && mise x -- gradle :cli:linkReleaseExecutableLinuxX64 --console=plain"},
				{
					// generate_module.py needs the MinGW-w64 sysroot before any cinterop runs; a one-line mingw_x64 compile downloads it.
					name: "Fetch the Kotlin/Native MinGW-w64 sysroot"
					run:  "echo 'fun main() {}' > $RUNNER_TEMP/fetch.kt && mise x -- $HOME/.konan/kotlin-native-prebuilt-linux-x86_64-\(_kotlinVersion)/bin/kotlinc-native -target mingw_x64 $RUNNER_TEMP/fetch.kt -o $RUNNER_TEMP/fetch"
				},
				{name: "Generate definitions and link sample.exe and integration.exe", run: "mise x -- gradle :sample:linkReleaseExecutableMingwX64 :integration:linkReleaseExecutableMingwX64 -PnatigenKotlin=\(_natigenKotlin) --console=plain"},
				{name: "Check PE imports", run: "python3 tools/verify_imports.py \(_sampleExe) --objdump /usr/lib/llvm-\(_llvmMajor)/bin/llvm-objdump"},
				{uses: "actions/upload-artifact@v4", with: {name: "sample-mingwX64", path: _sampleExe, "if-no-files-found": "error"}},
				{uses: "actions/upload-artifact@v4", with: {name: "integration-mingwX64", path: _integrationExe, "if-no-files-found": "error"}},
			]
		}
		runtime: {
			name:      "Run sample.exe on Windows x64"
			needs:     "native"
			"runs-on": "windows-2025"
			steps: [
				{uses: "actions/download-artifact@v4", with: name: "sample-mingwX64"},
				{uses: "actions/download-artifact@v4", with: name: "integration-mingwX64"},
				{name: "Run sample.exe", run: "./sample.exe", shell: "pwsh"},
				// The harness prints PASS, FAIL or SKIP per case and exits nonzero if any case fails.
				{name: "Run the integration tests", run: "./integration.exe", shell: "pwsh"},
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
