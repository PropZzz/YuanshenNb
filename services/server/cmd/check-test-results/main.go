// Command check-test-results ensures CI actually ran PostgreSQL tests without skips.
package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"strings"
)

func checkReport(reader io.Reader) error {
	decoder := json.NewDecoder(reader)
	activeTests, activePackages := map[string]bool{}, map[string]bool{}
	passed, postgres := 0, 0
	for {
		var event struct{ Action, Package, Test string }
		if err := decoder.Decode(&event); errors.Is(err, io.EOF) {
			break
		} else if err != nil {
			return fmt.Errorf("invalid test report: %w", err)
		}
		if event.Action == "fail" || (event.Action == "skip" && event.Test != "") {
			return errors.New("report contains failed or skipped tests")
		}
		if event.Test == "" {
			switch event.Action {
			case "start":
				activePackages[event.Package] = true
			case "pass", "skip":
				delete(activePackages, event.Package)
			}
			continue
		}
		key := event.Package + "/" + event.Test
		switch event.Action {
		case "run":
			activeTests[key] = true
		case "pass":
			delete(activeTests, key)
			passed++
			if strings.HasPrefix(event.Test, "TestPostgres") {
				postgres++
			}
		}
	}
	if len(activeTests) != 0 || len(activePackages) != 0 {
		return errors.New("test report is incomplete")
	}
	if passed == 0 || postgres == 0 {
		return errors.New("report must contain passing tests including PostgreSQL integration")
	}
	fmt.Printf("Verified %d passing test results, including %d PostgreSQL results; no skipped tests.\n", passed, postgres)
	return nil
}

func main() {
	if err := checkReport(os.Stdin); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}
