import React, { useState } from 'react';
import { request, ApiResponse } from '../../api/httpClient';

export interface UserScope {
  id: number;
  ipAddress: string | null;
  applicationName: string | null;
}

export interface AuthUser {
  id: number;
  email: string;
  fullName: string;
  role: string;
  status: string;
  scopes: UserScope[];
}

interface LoginFormProps {
  onLoginSuccess: (user: AuthUser) => void;
}

export const LoginForm: React.FC<LoginFormProps> = ({ onLoginSuccess }) => {
  const [logoAvailable, setLogoAvailable] = useState(true);
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setLoading(true);

    try {
      const response = await request<ApiResponse<AuthUser>>('/api/auth/login', {
        method: 'POST',
        body: JSON.stringify({ email, password }),
      });

      if (response.success && response.data) {
        onLoginSuccess(response.data);
      } else {
        setError(response.error?.message || 'Login failed');
      }
    } catch (err: unknown) {
      if (err && typeof err === 'object' && 'error' in err) {
        const apiErr = (err as ApiResponse<unknown>).error;
        setError(apiErr?.message || 'Invalid credentials or server error');
      } else {
        setError('Network error or server unreachable');
      }
    } finally {
      setLoading(false);
    }
  };

  return (
    <main className="account-page">
      <div className="login-card">
        <div className="login-banner">
          {logoAvailable && (
            <img
              src="/assets/transunion-cibil-logo.svg"
              alt="TransUnion CIBIL"
              onError={() => setLogoAvailable(false)}
              style={{
                display: 'block',
                width: 'min(195px, 70%)',
                height: 'auto',
                maxHeight: '56px',
                objectFit: 'contain',
                margin: '0 auto 1rem',
              }}
            />
          )}
          <div className="brand-badge" style={{ marginBottom: '0.6rem' }}>
            VAPT
          </div>
          <h2>VAPT Management Platform</h2>
          <p>TransUnion CIBIL Information Security</p>
        </div>

        <form onSubmit={handleSubmit} className="login-form">
          {error && (
            <div className="inline-error" role="alert">
              {error}
            </div>
          )}

          <label htmlFor="email">
            Email Address
            <input
              id="email"
              type="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="name@transunion.com"
              autoComplete="username"
            />
          </label>

          <label htmlFor="password">
            Password
            <input
              id="password"
              type="password"
              required
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="Enter your password"
              autoComplete="current-password"
            />
          </label>

          <button type="submit" className="primary-button" disabled={loading} style={{ width: '100%', padding: '0.72rem' }}>
            {loading ? 'Authenticating...' : 'Sign In'}
          </button>

          <div className="login-footer">
            Authorized Personnel Only · Local Application Authentication
          </div>
        </form>
      </div>
    </main>
  );
};
