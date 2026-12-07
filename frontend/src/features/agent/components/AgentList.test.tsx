// @vitest-environment jsdom
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, waitFor, cleanup } from '@testing-library/react';
import React from 'react';
import AgentList from './AgentList';
import { agentApi } from '../api/agentApi';
import { Toaster } from '@/shared/components/ui/sonner';
import { toast } from 'sonner';

vi.mock('../api/agentApi');
vi.mock('sonner', async () => {
    const actual = await vi.importActual('sonner');
    return {
        ...actual,
        toast: {
            success: vi.fn(),
            error: vi.fn()
        }
    };
});

// Mock ResizeObserver for shadcn/ui Alert Dialog if necessary
global.ResizeObserver = class ResizeObserver {
    observe() {}
    unobserve() {}
    disconnect() {}
};

Object.defineProperty(window, 'matchMedia', {
    writable: true,
    value: vi.fn().mockImplementation(query => ({
        matches: false,
        media: query,
        onchange: null,
        addListener: vi.fn(),
        removeListener: vi.fn(),
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
        dispatchEvent: vi.fn(),
    })),
});

describe('AgentList', () => {
    beforeEach(() => {
        vi.clearAllMocks();
        // Setup mock agents
        vi.mocked(agentApi.getAgents).mockResolvedValue([
            {
                id: '1',
                name: 'Agent 1',
                description: '',
                status: 'READY',
                createdAt: '2026-01-01T00:00:00Z',
                updatedAt: '2026-01-01T00:00:00Z',
            }
        ]);
    });

    afterEach(() => {
        cleanup();
    });

    it('should successfully delete an agent and remove it from the list', async () => {
        vi.mocked(agentApi.deleteAgent).mockResolvedValue(undefined);

        render(
            <>
                <Toaster />
                <AgentList selectedAgentId={null} onSelectAgent={vi.fn()} />
            </>
        );

        // Wait for agents to load
        await waitFor(() => expect(screen.getByText('Agent 1')).toBeTruthy());

        // Click delete icon (assuming it's rendering)
        const deleteButtons = screen.getAllByRole('button').filter(b => !b.textContent || b.textContent === '');
        // The last button might be the Add button, we need the trash button. Actually, we can just find it by class or assuming there's an SVG.
        // Alert Dialog trigger is a button without text (it has a Trash2 icon).
        const trigger = deleteButtons.find(b => b.className.includes('opacity-0'));
        fireEvent.click(trigger!);

        // Wait for modal to open
        await waitFor(() => expect(screen.getByText('Delete Agent 1?')).toBeTruthy());

        // Click confirm
        fireEvent.click(screen.getByText('Delete'));

        // Verify API was called
        await waitFor(() => expect(agentApi.deleteAgent).toHaveBeenCalledWith('1'));

        // Verify toast was shown
        expect(toast.success).toHaveBeenCalledWith("Agent deleted successfully");

        // Verify agent was removed
        expect(screen.queryByText('Agent 1')).toBeNull();
    });

    it('should display conflict message on 409 and keep agent in list', async () => {
        const conflictError = new Error("Cannot delete agent while a real-time session is active. End the session and try again.");
        vi.mocked(agentApi.deleteAgent).mockRejectedValue(conflictError);

        render(
            <>
                <Toaster />
                <AgentList selectedAgentId={null} onSelectAgent={vi.fn()} />
            </>
        );

        await waitFor(() => expect(screen.getByText('Agent 1')).toBeTruthy());

        const deleteButtons = screen.getAllByRole('button').filter(b => b.className.includes('opacity-0'));
        fireEvent.click(deleteButtons[0]);

        await waitFor(() => expect(screen.getByText('Delete Agent 1?')).toBeTruthy());

        fireEvent.click(screen.getByText('Delete'));

        await waitFor(() => expect(agentApi.deleteAgent).toHaveBeenCalledWith('1'));

        // Verify toast error was shown with specific message
        expect(toast.error).toHaveBeenCalledWith(conflictError.message);

        // Verify agent remains in the list
        expect(screen.getByText('Agent 1')).toBeTruthy();
    });
});
