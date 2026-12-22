package config

import (
	"os"
	"os/exec"
	"testing"
)

func TestRelay(t *testing.T) {
	if os.Getenv("SHIXU_TEST_CHILD") != "" {
		var b [128]byte
		n, _ := os.Stdin.Read(b[:])
		if string(b[:n]) != `["a@example.org","012345"]` {
			os.Exit(2)
		}
		os.Stdout.WriteString(os.Getenv("SHIXU_TEST_CHILD"))
		os.Exit(0)
	}
	for _, s := range []string{"ACCEPTED", "NO"} {
		cmd := exec.Command(os.Args[0], "-test.run=^TestRelay$")
		cmd.Env = append(os.Environ(), "SHIXU_TEST_CHILD="+s)
		if (relayRun(cmd, "a@example.org", "012345") == nil) != (s == "ACCEPTED") {
			t.Fatal("relay status")
		}
	}
}
