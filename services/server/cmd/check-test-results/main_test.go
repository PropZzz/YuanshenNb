package main

import (
	"strings"
	"testing"
)

func TestCheckReport(t *testing.T) {
	for _, test := range []struct {
		name, report string
		valid        bool
	}{
		{"real_postgres", `{"Action":"start","Package":"p"}
{"Action":"run","Package":"p","Test":"TestPostgresIsolation"}
{"Action":"pass","Package":"p","Test":"TestPostgresIsolation"}
{"Action":"pass","Package":"p"}
{"Action":"skip","Package":"tool"}`, true},
		{"empty", "", false},
		{"bad_json", "not json", false},
		{"skipped_test", `{"Action":"skip","Package":"p","Test":"TestPostgresIsolation"}`, false},
		{"failure", `{"Action":"fail","Package":"p"}`, false},
		{"unit_only", `{"Action":"pass","Package":"p","Test":"TestUnit"}`, false},
		{"running_test", `{"Action":"run","Package":"p","Test":"TestPending"}
{"Action":"pass","Package":"p","Test":"TestPostgresIsolation"}`, false},
		{"running_package", `{"Action":"start","Package":"p"}
{"Action":"pass","Package":"p","Test":"TestPostgresIsolation"}`, false},
		{"truncated_json", `{"Action":"pass","Package":"p","Test":"TestPostgresIsolation"}
{`, false},
	} {
		t.Run(test.name, func(t *testing.T) {
			if err := checkReport(strings.NewReader(test.report)); (err == nil) != test.valid {
				t.Fatalf("valid=%v, got %v", test.valid, err)
			}
		})
	}
}
