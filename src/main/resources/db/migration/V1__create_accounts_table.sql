-- Enable UUID extension
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- Accounts table
CREATE TABLE IF NOT EXISTS accounts (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    account_number VARCHAR(50) UNIQUE NOT NULL,
    account_type VARCHAR(20) NOT NULL CHECK (account_type IN ('USER', 'MERCHANT', 'FEE', 'SETTLEMENT', 'SYSTEM')),
    user_id UUID,
    account_name VARCHAR(255) NOT NULL,
    currency VARCHAR(3) DEFAULT 'USD',
    is_active BOOLEAN DEFAULT true,
    metadata JSONB,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    version INTEGER DEFAULT 0
);

-- Seed default accounts
INSERT INTO accounts (account_number, account_type, account_name, currency) 
VALUES 
    ('SYS-001', 'SYSTEM', 'System Account', 'USD'),
    ('FEE-001', 'FEE', 'Fee Collection Account', 'USD'),
    ('SETTLE-001', 'SETTLEMENT', 'Settlement Account', 'USD')
ON CONFLICT (account_number) DO NOTHING;

CREATE INDEX idx_accounts_account_number ON accounts(account_number);
CREATE INDEX idx_accounts_user_id ON accounts(user_id);
CREATE INDEX idx_accounts_account_type ON accounts(account_type);
CREATE INDEX idx_accounts_is_active ON accounts(is_active);
