package main

import (
	"crypto/rand"
	"errors"
	"io"
	"os"
	"path/filepath"
	"strings"
	"syscall"
)

const configName = "config.yaml"

func owned(info os.FileInfo) bool {
	return info != nil && int(info.Sys().(*syscall.Stat_t).Uid) == os.Geteuid() && info.Mode().Perm()&0022 == 0
}

func regular(info os.FileInfo) bool {
	return owned(info) && info.Mode().IsRegular() && info.Sys().(*syscall.Stat_t).Nlink == 1
}

// The executable is installed by Android, independently of the KernelSU module.
// Verify the module identity, not the presence of a companion executable there.
func isProxyLink(mod string) bool {
	dir, err := os.OpenRoot(mod)
	if err != nil {
		return false
	}
	defer dir.Close()
	prop, info := existing(dir, "module.prop")
	if prop == nil {
		return false
	}
	defer prop.Close()
	const limit = 16 << 10
	if info.Size() > limit {
		return false
	}
	content, err := io.ReadAll(io.LimitReader(prop, limit+1))
	if err != nil || len(content) > limit {
		return false
	}
	found := false
	for line := range strings.SplitSeq(string(content), "\n") {
		key, value, ok := strings.Cut(line, "=")
		if ok && strings.TrimSpace(key) == "id" {
			if found || strings.TrimSpace(value) != "proxylink" {
				return false
			}
			found = true
		}
	}
	return found
}

func enabled(adb string, data os.FileInfo) bool {
	parent, err := os.Lstat(filepath.Dir(adb))
	if err != nil || !parent.IsDir() {
		return false
	}
	modules := filepath.Join(adb, "modules")
	mod := filepath.Join(modules, "proxylink")
	for _, path := range []string{adb, modules, mod} {
		info, err := os.Lstat(path)
		if err != nil || !owned(info) || !info.IsDir() {
			return false
		}
	}
	if !isProxyLink(mod) {
		return false
	}
	for _, marker := range []string{"disable", "remove"} {
		if _, err := os.Lstat(filepath.Join(mod, marker)); !errors.Is(err, os.ErrNotExist) {
			return false
		}
	}
	live, err := os.Lstat(filepath.Join(adb, "proxylink"))
	return err == nil && owned(live) && live.IsDir() && live.Mode().Perm() == 0700 && os.SameFile(live, data)
}

// Lstat before opening to reject devices, pipes and links. Check the opened
// descriptor too, and keep it pinned while the lifecycle lock is held.
func existing(dir *os.Root, name string) (*os.File, os.FileInfo) {
	info, err := dir.Lstat(name)
	if err != nil || !regular(info) {
		return nil, nil
	}
	f, err := dir.OpenFile(name, os.O_RDONLY|syscall.O_NONBLOCK, 0)
	if err != nil {
		return nil, nil
	}
	opened, err := f.Stat()
	if err != nil || !regular(opened) || !os.SameFile(info, opened) {
		f.Close()
		return nil, nil
	}
	return f, opened
}

func cacheAvailable(dir *os.Root, name string) bool {
	parent, err := dir.Lstat("proxy_providers")
	if errors.Is(err, os.ErrNotExist) {
		return true
	}
	if err != nil || !owned(parent) || !parent.IsDir() {
		return false
	}
	_, err = dir.Lstat(name)
	return errors.Is(err, os.ErrNotExist)
}

func update(adb string, r request) int {
	path := filepath.Join(adb, "proxylink")
	data, err := os.Lstat(path)
	if err != nil || !enabled(adb, data) {
		return unavailable
	}
	dir, err := os.OpenRoot(path)
	if err != nil {
		return unavailable
	}
	defer dir.Close()
	opened, err := dir.Stat(".")
	if err != nil || !os.SameFile(data, opened) {
		return unavailable
	}
	lock, lockInfo := existing(dir, ".lock")
	if lock == nil {
		return unavailable
	}
	defer lock.Close()
	if err := syscall.Flock(int(lock.Fd()), syscall.LOCK_EX|syscall.LOCK_NB); err != nil {
		if errors.Is(err, syscall.EWOULDBLOCK) {
			return busy
		}
		return unavailable
	}
	config, original := existing(dir, configName)
	if config == nil {
		return unavailable
	}
	defer config.Close()
	content, err := io.ReadAll(io.LimitReader(config, maxConfig+1))
	if err != nil {
		return unavailable
	}
	cache := "./proxy_providers/proxylink-" + rand.Text() + ".yaml"
	before := string(content)
	after, code := addProvider(before, r, cache)
	if code != confirmed {
		return code
	}
	ready := func() int {
		if !enabled(adb, data) || !cacheAvailable(dir, cache) {
			return unavailable
		}
		if now, err := dir.Lstat(".lock"); err != nil || !regular(now) || !os.SameFile(lockInfo, now) {
			return busy
		}
		return confirmed
	}
	parent, err := dir.Open(".")
	if err != nil {
		return unavailable
	}
	defer parent.Close()
	return publish(dir, original, before, after, ready, parent.Sync)
}

func sameVersion(current, info os.FileInfo) bool {
	return os.SameFile(current, info) && current.ModTime().Equal(info.ModTime()) &&
		current.Size() == info.Size() && current.Mode() == info.Mode()
}

// A non-cooperating editor can replace an inode or rewrite it in place.
func verify(dir *os.Root, info os.FileInfo, content string) int {
	f, current := existing(dir, configName)
	if f == nil {
		return unavailable
	}
	defer f.Close()
	if !sameVersion(current, info) {
		return busy
	}
	b, err := io.ReadAll(io.LimitReader(f, maxConfig+1))
	if err != nil {
		return unavailable
	}
	if string(b) != content {
		return busy
	}
	return confirmed
}

// Same-directory publication. Keep the old inode until the rename is durable
// and the committed bytes have been checked. Never roll back over another edit.
func publish(dir *os.Root, original os.FileInfo, before, after string, ready func() int, syncDir func() error) int {
	stage := ".subscription-" + rand.Text()
	backup := stage + ".old"
	f, err := dir.OpenFile(stage, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
	if err != nil {
		return unavailable
	}
	defer dir.Remove(stage)
	_, writeErr := f.WriteString(after)
	staged, statErr := f.Stat()
	syncErr := f.Sync()
	if f.Close() != nil || writeErr != nil || statErr != nil || syncErr != nil || staged.Mode().Perm() != 0600 {
		return unavailable
	}
	if code := ready(); code != confirmed {
		return code
	}
	if code := verify(dir, original, before); code != confirmed {
		return code
	}
	if err := dir.Link(configName, backup); err != nil {
		return unavailable
	}
	old, err := dir.Lstat(backup)
	current, statErr := dir.Lstat(configName)
	if err != nil || statErr != nil || !sameVersion(old, original) || !sameVersion(current, original) {
		dir.Remove(backup)
		return busy
	}
	if err := dir.Rename(stage, configName); err != nil {
		dir.Remove(backup)
		return unavailable
	}
	code := ready()
	if code == confirmed && syncDir() != nil {
		code = unavailable
	}
	switch verify(dir, staged, after) {
	case busy:
		dir.Remove(backup)
		return busy
	case unavailable:
		code = unavailable
	}
	if code == confirmed && dir.Remove(backup) == nil {
		return confirmed
	}
	current, err = dir.Lstat(configName)
	if err != nil || !sameVersion(current, staged) {
		dir.Remove(backup)
		return busy
	}
	// If the filesystem refuses restoration, retain the private recovery link.
	if dir.Rename(backup, configName) != nil || syncDir() != nil || code == confirmed {
		return unavailable
	}
	return code
}
