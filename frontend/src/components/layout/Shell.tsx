import {MappingRefresh} from '../../features/cmdb/MappingRefresh';
import React, { useEffect, useState } from 'react';
import { request, ApiResponse } from '../../api/httpClient';
import { LoginForm, AuthUser } from '../../features/auth/LoginForm';
import { ReportSectionPage } from '../../features/reports/ReportSectionPage';
import { ReportSectionsPage } from '../../features/reports/ReportSectionsPage';
import { CmdbManagementPage } from '../../features/cmdb/CmdbManagementPage';
import { ExecutiveDashboardPage } from '../../features/reports/ExecutiveDashboardPage';
import { AdminUsersPage } from '../../features/user/AdminUsersPage';
import { ActivateAccountPage } from '../../features/auth/ActivateAccountPage';
import { ChangePasswordDialog } from '../../features/auth/ChangePasswordDialog';
import { APPSEC_REPORT_ID, isReportType, REPORT_SECTIONS } from '../../features/reports/reportTypes';

import { cibilLogo } from '../../styles/brand';
import { ThemeToggle } from '../../styles/Theme';

interface ShellProps {
  children?: React.ReactNode;
}

interface HealthStatus {
  status: string;
}

export const Shell: React.FC<ShellProps> = ({ children }) => {
  const [currentUser, setCurrentUser] = useState<AuthUser | null>(null);
  const [authChecking, setAuthChecking] = useState<boolean>(true);
  const [health, setHealth] = useState<string>('Checking...');
  const [activeSection, setActiveSection] = useState<string>(() => {
    const section = new URLSearchParams(window.location.search).get('section');
    return isReportType(section) ? section : 'REPORT_SECTIONS';
  });
  const [changePasswordOpen, setChangePasswordOpen] = useState(false);
  const [compact, setCompact] = useState(() => window.matchMedia('(max-width: 900px)').matches);
  const [mobileOpen, setMobileOpen] = useState(false);
  const [desktopOpen, setDesktopOpen] = useState(true);
  const sidebarOpen = compact ? mobileOpen : desktopOpen;

  useEffect(() => {
    const query = window.matchMedia('(max-width: 900px)');
    const sync = () => {
      setCompact(query.matches);
      setMobileOpen(false);
    };
    sync();
    query.addEventListener('change', sync);
    return () => query.removeEventListener('change', sync);
  }, []);

  useEffect(() => {
    if (!mobileOpen) return;
    const dismiss = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setMobileOpen(false);
        document.getElementById('navigation-toggle')?.focus();
      }
    };
    window.addEventListener('keydown', dismiss);
    return () => window.removeEventListener('keydown', dismiss);
  }, [mobileOpen]);

  useEffect(() => {
    const onPopState = () => {
      const section = new URLSearchParams(window.location.search).get('section');
      setMobileOpen(false);
      setActiveSection(section || 'REPORT_SECTIONS');
    };
    window.addEventListener('popstate', onPopState);
    return () => window.removeEventListener('popstate', onPopState);
  }, []);

  useEffect(() => {
    const requireLogin = () => setCurrentUser(null);
    window.addEventListener('vapt:auth-required', requireLogin);
    return () => window.removeEventListener('vapt:auth-required', requireLogin);
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    let active = true;
    const timeout = window.setTimeout(() => controller.abort(), 10_000);

    // Materialize the CSRF cookie before any later state-changing request.
    // Login is exempt from CSRF, so without this bootstrap the first uploads,
    // CMDB confirmations and admin actions are rejected with HTTP 403.
    const initialize = async () => {
      try {
        try {
          await request<ApiResponse<string>>('/api/auth/csrf', { signal: controller.signal });
        } catch (error) {
          if (controller.signal.aborted) throw error;
          // Preserve the existing offline/login fallback when CSRF bootstrap fails quickly.
        }
        if (controller.signal.aborted) throw new Error('Authentication bootstrap timed out');

        const [healthResult, authResult] = await Promise.allSettled([
          request<HealthStatus>('/actuator/health', { signal: controller.signal }),
          request<ApiResponse<AuthUser>>('/api/auth/me', { signal: controller.signal }),
        ]);
        if (!active) return;
        setHealth(healthResult.status === 'fulfilled' ? healthResult.value.status : 'OFFLINE');
        const auth = authResult.status === 'fulfilled' ? authResult.value : null;
        setCurrentUser(auth?.success && auth.data ? auth.data : null);
      } catch {
        if (!active) return;
        setHealth('OFFLINE');
        setCurrentUser(null);
      } finally {
        window.clearTimeout(timeout);
        if (active) setAuthChecking(false);
      }
    };

    void initialize();
    return () => {
      active = false;
      window.clearTimeout(timeout);
      controller.abort();
    };
  }, []);

  const handleLogout = async () => {
    try {
      await request<ApiResponse<string>>('/api/auth/logout', { method: 'POST' });
    } catch {
      // ignore
    } finally {
      setCurrentUser(null);
    }
  };

  if (window.location.pathname === '/activate') return <ActivateAccountPage />;

  if (authChecking) {
    return (
      <div className="account-page">
        <p style={{ color: 'var(--color-navy-900)', fontWeight: 600 }}>Loading VAPT Management Platform...</p>
      </div>
    );
  }

  if (!currentUser) {
    return <LoginForm onLoginSuccess={(user) => setCurrentUser(user)} />;
  }

  const reportSections = REPORT_SECTIONS;
  const reportGroups = [
    { label: 'Vulnerability Assessment (VA)', ids: ['gcp-va', 'internal-va', 'wiz-va'] },
    { label: 'Penetration Testing (PT)', ids: [APPSEC_REPORT_ID, 'verizon-network-pt', 'verizon-gcp-pt'] },
  ];

  const selectedReportSection = reportSections.find((section) => section.id === activeSection);
  const navigateToSection = (sectionId: string) => {
    const params = new URLSearchParams({ section: sectionId });
    if (reportSections.some((section) => section.id === sectionId)) params.set('tab', 'Dashboard');
    window.history.pushState({ section: sectionId }, '', `${window.location.pathname}?${params.toString()}`);
    // If CSS switched to drawer mode before the media-query listener ran, close both states.
    if (window.matchMedia('(max-width: 900px)').matches) {
      if (!compact) setDesktopOpen(false);
      setCompact(true);
      document.getElementById('navigation-toggle')?.focus();
    }
    setActiveSection(sectionId);
    setMobileOpen(false);
  };

  return (
    <div className="app-shell">
      {/* Header */}
      <header className="app-header">
        <div className="app-header-brand">
          <button
            type="button"
            id="navigation-toggle"
            aria-controls="primary-navigation"
            className="app-menu-toggle"
            aria-label={sidebarOpen ? 'Close navigation menu' : 'Open navigation menu'}
            aria-expanded={sidebarOpen}
            onClick={() => compact ? setMobileOpen(!mobileOpen) : setDesktopOpen(!desktopOpen)}
          >
            ☰
          </button>
          <img className="app-brand-logo" src={cibilLogo} alt="TransUnion CIBIL" width="150" height="40" />
          <div className="app-header-title-group">
            <h1 className="app-header-title">VAPT Management Platform</h1>
          </div>
        </div>

        <div className="app-header-meta">
          <span className="header-health">
            <span className={`health-dot ${health === 'UP' ? 'is-up' : 'is-down'}`} aria-hidden="true" />
            <strong>{health === 'UP' ? 'System online' : health === 'Checking...' ? 'Checking system' : 'System unavailable'}</strong>
          </span>

          <span className="header-divider" aria-hidden="true" />

          <span className="header-user">
            <span className="header-user-name" title={`${currentUser.fullName} (${currentUser.email})`}>
              {currentUser.fullName}
            </span>
            <span className={`role-pill ${currentUser.role === 'ADMIN' ? 'is-admin' : 'is-user'}`}>
              {currentUser.role}
            </span>
          </span>

          <ThemeToggle />
          <button type="button" className="header-action-btn" onClick={() => setChangePasswordOpen(true)}>
            Change password
          </button>
          <button type="button" className="header-action-btn" onClick={handleLogout}>
            Sign Out
          </button>
        </div>
      </header>

      {/* Main body: sidebar + content */}
      <div className="app-body">
        <div
          className={`sidebar-backdrop${sidebarOpen ? ' is-open' : ''}`}
          aria-hidden="true"
          onClick={() => setMobileOpen(false)}
        />

        {/* Left Sidebar */}
        <aside id="primary-navigation" aria-hidden={!sidebarOpen} className={`app-sidebar${sidebarOpen ? ' is-open' : ''}`} aria-label="Primary navigation">
          {currentUser.role !== 'USER' && <button
            type="button"
            className={`sidebar-link sidebar-link-bold ${activeSection === 'EXECUTIVE' ? 'active' : ''}`}
            onClick={() => navigateToSection('EXECUTIVE')}
          >
            Executive Summary
          </button>}
          <button
            type="button"
            className={`sidebar-link sidebar-link-bold ${activeSection === 'REPORT_SECTIONS' ? 'active' : ''}`}
            onClick={() => navigateToSection('REPORT_SECTIONS')}
          >
            All Report Sources
          </button>
          {reportGroups.map((group) => (
            <section className="sidebar-group" key={group.label} aria-label={group.label}>
              <h2>{group.label}</h2>
              {group.ids.map((id) => {
                const report = reportSections.find((item) => item.id === id);
                if (!report) return null;
                return (
                  <button
                    type="button"
                    key={id}
                    className={`sidebar-link sidebar-link-nested ${activeSection === id ? 'active' : ''}`}
                    onClick={() => navigateToSection(id)}
                  >
                    {report.name}
                  </button>
                );
              })}
            </section>
          ))}
          {currentUser.role === 'ADMIN' && (
            <section className="sidebar-group" aria-label="Administration">
              <h2>Administration</h2>
              <button
                type="button"
                className={`sidebar-link sidebar-link-bold ${activeSection.startsWith('CMDB') ? 'active' : ''}`}
                onClick={() => navigateToSection('CMDB')}
              >
                CMDB
              </button>
              <button
                type="button"
                className={`sidebar-link sidebar-link-bold ${activeSection === 'ADMIN_USERS' ? 'active' : ''}`}
                onClick={() => navigateToSection('ADMIN_USERS')}
              >
                User &amp; Scope Management
              </button>
            </section>
          )}
        </aside>

        {/* Content Area */}
        <main className="app-main">
          <MappingRefresh key={currentUser.email} admin={currentUser.role==='ADMIN'} cmdb={activeSection.startsWith('CMDB')}/>
          {selectedReportSection ? (
            <ReportSectionPage key={selectedReportSection.id} section={selectedReportSection} role={currentUser.role} email={currentUser.email} />
          ) : activeSection === 'ADMIN_USERS' && currentUser.role === 'ADMIN' ? (
            <AdminUsersPage />
          ) : activeSection.startsWith('CMDB') && currentUser.role === 'ADMIN' ? (
            <CmdbManagementPage focusDatasetId={activeSection.split(':')[1]} />
          ) : activeSection === 'EXECUTIVE' && currentUser.role !== 'USER' ? (
            <ExecutiveDashboardPage sections={reportSections} onSelect={navigateToSection} />
          ) : activeSection === 'REPORT_SECTIONS' ? (
            <ReportSectionsPage sections={reportSections} onSelect={navigateToSection} />
          ) : children ? (
            children
          ) : (
            <div className="report-card">
              <h3>Phase 2 — Identity &amp; Security Active</h3>
              <p className="muted" style={{ marginBottom: '1.25rem' }}>
                Active Navigation: <strong>{activeSection}</strong>
              </p>

              <div className="metric-grid" style={{ marginBottom: '1.25rem' }}>
                <div>
                  <span>Authenticated As</span>
                  <strong style={{ fontSize: '1.05rem', wordBreak: 'break-word' }}>{currentUser.email}</strong>
                  <small className="muted">Role: {currentUser.role} · Status: {currentUser.status}</small>
                </div>

                <div>
                  <span>Assigned Scope</span>
                  <strong style={{ fontSize: '1.05rem' }}>
                    {currentUser.role === 'ADMIN' || currentUser.role === 'EXECUTIVE' ? 'All report dashboards (read-only)' : `${currentUser.scopes.length} Asset Scope(s)`}
                  </strong>
                  <small className="muted">Enforced by backend on every query</small>
                </div>

                <div>
                  <span>Security Session</span>
                  <strong style={{ fontSize: '1.05rem', color: 'var(--color-success)' }}>Active (Session Cookie)</strong>
                  <small className="muted">CSRF Protection Enabled</small>
                </div>

                <div>
                  <span>Audit Logging</span>
                  <strong style={{ fontSize: '1.05rem' }}>Audit Events Tracked</strong>
                  <small className="muted">Logins, Lockouts, Scope Updates</small>
                </div>
              </div>

              {currentUser.role === 'USER' && (
                <div className="report-notice">
                  <h4>Your Permitted Asset/Application Scopes</h4>
                  {currentUser.scopes.length === 0 ? (
                    <p className="muted">No manual scopes. Your Owner, CM5 and CM6 mappings still apply.</p>
                  ) : (
                    <ul className="cmdb-version-list">
                      {currentUser.scopes.map((s) => (
                        <li key={s.id}>
                          <strong>IP:</strong> {s.ipAddress || 'Any'} | <strong>Application:</strong> {s.applicationName || 'Any'}
                        </li>
                      ))}
                    </ul>
                  )}
                </div>
              )}
            </div>
          )}
        </main>
      </div>
      {changePasswordOpen && <ChangePasswordDialog onClose={() => setChangePasswordOpen(false)} />}
    </div>
  );
};
