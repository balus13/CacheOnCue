package cacheoncue

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"time"
)

const maxBody = 1 << 20

var tokenPattern = regexp.MustCompile("^[A-Za-z0-9._~-]{32,256}$")

var errConflict = errors.New("cacheoncue: obsolete revision")

var ErrProtocol = errors.New("cacheoncue: invalid planning message")

type Scope struct {
	Version  string `json:"version"`
	Domain   string `json:"domain"`
	Source   string `json:"source"`
	Cycle    string `json:"cycle"`
	Revision string `json:"revision"`
	Cutoff   string `json:"cutoff"`
}

type Job struct {
	Key      string `json:"key"`
	Tier     string `json:"tier"`
	Due      string `json:"due"`
	Deadline string `json:"deadline"`
}

type Plan struct {
	Scope   Scope  `json:"scope"`
	Profile string `json:"profile"`
	Reason  string `json:"reason"`
	Jobs    []Job  `json:"jobs"`
}

type Client struct {
	url, token string
	http       *http.Client
	now        func() time.Time
}

// NewClient connects directly to a trusted local engine without proxies or redirects.
func NewClient(port int, token string, timeout time.Duration, now func() time.Time) (*Client, error) {
	if port < 1 || port > 65535 || !tokenPattern.MatchString(token) || timeout <= 0 || timeout > time.Minute {
		return nil, errors.New("cacheoncue: invalid engine configuration")
	}
	if now == nil {
		now = time.Now
	}
	return &Client{
		url: "http://127.0.0.1:" + strconv.Itoa(port) + "/v1/", token: token, now: now,
		http: &http.Client{
			Timeout:       timeout,
			Transport:     &http.Transport{DisableKeepAlives: true},
			CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
		},
	}, nil
}

func (c *Client) post(ctx context.Context, path string, body []byte, out any) error {
	if len(body) > maxBody {
		return ErrProtocol
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.url+path, bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+c.token)
	req.Header.Set("Content-Type", "application/json")
	resp, err := c.http.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusConflict && path == "claim" {
		return errConflict
	}
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("cacheoncue: %s returned HTTP %d", path, resp.StatusCode)
	}
	data, err := io.ReadAll(io.LimitReader(resp.Body, maxBody+1))
	if err != nil {
		return err
	}
	if len(data) > maxBody || json.Unmarshal(data, out) != nil || !bytes.HasPrefix(bytes.TrimSpace(data), []byte("{")) {
		return ErrProtocol
	}
	return nil
}

func (j Job) window() (time.Time, time.Time, bool) {
	a, e1 := time.Parse(time.RFC3339Nano, j.Due)
	b, e2 := time.Parse(time.RFC3339Nano, j.Deadline)
	return a, b, e1 == nil && e2 == nil && len(j.Due) <= 24 && len(j.Deadline) <= 24 && a.Before(b) && j.Tier == "HOT" &&
		strings.HasSuffix(j.Due, "Z") && strings.HasSuffix(j.Deadline, "Z")
}

// Plan accepts the engine's v1 ProtoJSON request, including history and trial data.
func (c *Client) Plan(ctx context.Context, body []byte) (Plan, error) {
	var in struct {
		Scope      Scope
		Candidates []struct{ Key string }
	}
	if len(body) > maxBody || json.Unmarshal(body, &in) != nil || in.Scope.Version != "v1" || in.Scope.Revision == "" {
		return Plan{}, ErrProtocol
	}
	allowed := make(map[string]bool)
	for _, item := range in.Candidates {
		if item.Key == "" || allowed[item.Key] {
			return Plan{}, ErrProtocol
		}
		allowed[item.Key] = true
	}
	var p Plan
	if err := c.post(ctx, "plan", body, &p); err != nil {
		return Plan{}, err
	}
	if p.Scope != in.Scope || !(p.Profile == "ECONOMY" || p.Profile == "COVERAGE" ||
		(p.Profile == "DEMAND" && len(p.Jobs) == 0)) {
		return Plan{}, ErrProtocol
	}
	for _, j := range p.Jobs {
		if _, _, ok := j.window(); !ok || !allowed[j.Key] {
			return Plan{}, ErrProtocol
		}
		delete(allowed, j.Key)
	}
	return p, nil
}

// Prepare claims once, rechecks authorization and refreshes only an accepted job.
// A false result with no error means no work was admitted locally.
func (c *Cache[V]) Prepare(ctx context.Context, client *Client, p Plan, j Job, authorized func(string) bool) (bool, error) {
	start, end, valid := j.window()
	found := false
	for _, item := range p.Jobs {
		if item == j {
			found = true
			break
		}
	}
	if !valid || !found || client == nil || authorized == nil || (p.Profile != "ECONOMY" && p.Profile != "COVERAGE") {
		return false, ErrProtocol
	}
	eligible := func() bool {
		now := client.now()
		return !now.Before(start) && now.Before(end) && authorized(j.Key)
	}
	if !eligible() {
		return false, nil
	}
	data, err := json.Marshal(map[string]any{"scope": p.Scope, "key": j.Key})
	if err != nil {
		return false, err
	}
	var reply struct {
		Admission string
		Job       Job
	}
	if err := client.post(ctx, "claim", data, &reply); err == errConflict {
		return false, nil
	} else if err != nil {
		return false, err
	}
	if reply.Admission != "ACCEPTED" || reply.Job != j || !eligible() {
		return false, nil
	}
	_, err = c.Refresh(ctx, j.Key)
	return err == nil, err
}
