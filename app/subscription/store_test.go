package main

import (
	"errors"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
)

type sandbox struct {
	adb, data, mod, config string
}

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

func fixture(t *testing.T, source string) sandbox {
	t.Helper()
	adb := t.TempDir()
	data := filepath.Join(adb, "proxylink")
	mod := filepath.Join(adb, "modules", "proxylink")
	must(t, os.MkdirAll(mod, 0700))
	must(t, os.Mkdir(data, 0700))
	must(t, os.WriteFile(filepath.Join(mod, "module.prop"), []byte("id=proxylink\n"), 0600))
	must(t, os.WriteFile(filepath.Join(data, ".lock"), nil, 0600))
	config := filepath.Join(data, configName)
	must(t, os.WriteFile(config, []byte(source), 0600))
	return sandbox{adb, data, mod, config}
}

func (s sandbox) expect(t *testing.T, input string, want int) {
	t.Helper()
	var output strings.Builder
	got := run(strings.NewReader(input), &output, s.adb)
	marker := ""
	if want == 0 {
		marker = "proxylink:added\n"
	}
	if got != want || output.String() != marker {
		t.Fatalf("status %d, want %d; expected receipt: %t", got, want, output.String() == marker)
	}
}

func (s sandbox) read(t *testing.T) string {
	t.Helper()
	files, err := os.ReadDir(s.data)
	must(t, err)
	if len(files) != 2 {
		t.Fatal("unexpected staging or cache files")
	}
	b, err := os.ReadFile(s.config)
	must(t, err)
	return string(b)
}

func TestTemplateAndReceipt(t *testing.T) {
	template, err := os.ReadFile("../../module/config.yaml")
	must(t, err)
	original := "secret: \"synthetic\"\n" + string(template)
	s := fixture(t, original)
	old, err := os.Stat(s.config)
	must(t, err)
	s.expect(t, testInput, 0)
	info, err := os.Stat(s.config)
	must(t, err)
	if os.SameFile(info, old) || info.Mode().Perm() != 0600 {
		t.Fatal("configuration was not atomically replaced with mode 0600")
	}
	first := s.read(t)
	if strings.Contains(first, placeholder) || !strings.Contains(first, `url: "https://example.invalid/a?q=1&b=%2B+%23"`) {
		t.Fatal("placeholder not replaced or raw query not preserved")
	}
	prefix, _, _ := strings.Cut(original, "  订阅:\n")
	_, suffix, _ := strings.Cut(original, "    client-fingerprint: chrome\n")
	if !strings.HasPrefix(first, prefix) || !strings.HasSuffix(first, suffix) {
		t.Fatal("unrelated template bytes changed")
	}
	s.expect(t, strings.Replace(testInput, "/a?", "/b?", 1), 20)
	s.expect(t, strings.Replace(testInput, "Alpha", "Beta", 1), 20)
	s.expect(t, strings.Replace(testInput, "9090", "9091", 1), 25)
	s.expect(t, "{}", 24)
	if s.read(t) != first {
		t.Fatal("rejected request wrote to configuration")
	}
	s.expect(t, `{"port":9090,"name":"Beta","url":"http://example.invalid/b"}`, 0)
	providers := fields(parse(s.read(t))["proxy-providers"])
	a, b := scalar(fields(providers["Alpha"])["path"]), scalar(fields(providers["Beta"])["path"])
	if len(providers) != 2 || a == b || !strings.HasPrefix(a, "./proxy_providers/proxylink-") || !strings.HasSuffix(b, ".yaml") {
		t.Fatal("cache paths missing or not unique")
	}
}

func TestLifecycleGuard(t *testing.T) {
	s := fixture(t, endpoint)
	lock, err := os.Open(filepath.Join(s.data, ".lock"))
	must(t, err)
	must(t, syscall.Flock(int(lock.Fd()), syscall.LOCK_EX|syscall.LOCK_NB))
	s.expect(t, testInput, 22)
	must(t, lock.Close())
	for _, marker := range []string{"disable", "remove"} {
		path := filepath.Join(s.mod, marker)
		must(t, os.WriteFile(path, nil, 0600))
		s.expect(t, testInput, 23)
		must(t, os.Remove(path))
	}
	if s.read(t) != endpoint {
		t.Fatal("guard failure wrote configuration")
	}
	bad := fixture(t, "proxy-providers: [")
	bad.expect(t, testInput, 21)
	if bad.read(t) != "proxy-providers: [" {
		t.Fatal("malformed source overwritten")
	}
}

func TestRejectWrongModuleIdentity(t *testing.T) {
	s := fixture(t, endpoint)
	prop := filepath.Join(s.mod, "module.prop")
	for _, text := range []string{"", "id=other\n", "# id=proxylink\n", "id=proxylink\nid=other\n"} {
		must(t, os.WriteFile(prop, []byte(text), 0600))
		s.expect(t, testInput, unavailable)
	}
	must(t, os.Remove(prop))
	s.expect(t, testInput, unavailable)
	if s.read(t) != endpoint {
		t.Fatal("configuration modified without a matching module")
	}
}

func TestRejectUnsafePaths(t *testing.T) {
	for _, name := range []string{"proxylink", "proxylink/config.yaml", "proxylink/.lock", "modules", "modules/proxylink", "modules/proxylink/module.prop"} {
		s := fixture(t, endpoint)
		path := filepath.Join(s.adb, name)
		must(t, os.Rename(path, path+"-target"))
		must(t, os.Symlink(path+"-target", path))
		s.expect(t, testInput, 23)
		if b, err := os.ReadFile(s.config); err != nil || string(b) != endpoint {
			t.Fatal("link target modified")
		}
	}
	s := fixture(t, endpoint)
	must(t, os.Symlink(s.mod, filepath.Join(s.data, "proxy_providers")))
	s.expect(t, testInput, 23)
	must(t, os.Remove(filepath.Join(s.data, "proxy_providers")))
	must(t, os.Link(s.config, filepath.Join(s.adb, "other.yaml")))
	s.expect(t, testInput, 23)
	must(t, os.Remove(s.config))
	s.expect(t, testInput, 23)
	must(t, os.Mkdir(s.config, 0700))
	s.expect(t, testInput, 23)
}

func TestPublishConflictsAndRollback(t *testing.T) {
	for _, failure := range []string{"rewrite", "replace", "disabled", "sync", "late-edit"} {
		t.Run(failure, func(t *testing.T) {
			s := fixture(t, endpoint)
			dir, err := os.OpenRoot(s.data)
			must(t, err)
			defer dir.Close()
			original, err := dir.Stat(configName)
			must(t, err)
			want, code := endpoint, unavailable
			calls := 0
			ready := func() int {
				calls++
				switch failure {
				case "rewrite":
					want, code = strings.Replace(endpoint, "9090", "9091", 1), busy
					must(t, os.WriteFile(s.config, []byte(want), 0600))
					must(t, os.Chtimes(s.config, original.ModTime(), original.ModTime()))
				case "replace":
					code = busy
					must(t, os.WriteFile(s.config+"-edit", []byte(want), 0600))
					must(t, os.Rename(s.config+"-edit", s.config))
				case "disabled":
					if calls == 2 {
						return unavailable
					}
				}
				return confirmed
			}
			syncDir := func() error {
				if failure == "late-edit" {
					want, code = endpoint+"# newer\n", busy
					must(t, os.WriteFile(s.config, []byte(want), 0600))
				}
				if failure == "sync" {
					return errors.New("synthetic I/O error")
				}
				return nil
			}
			got := publish(dir, original, endpoint, endpoint+"# staged\n", ready, syncDir)
			if got != code || s.read(t) != want {
				t.Fatalf("wrong result after failure: %d", got)
			}
		})
	}
}
