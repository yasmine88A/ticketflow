import { HttpErrorResponse } from '@angular/common/http';
import { afterNextRender, Component, DestroyRef, ElementRef, inject, Injector, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { ApiService, AssistantEvent, AssistantTurn } from '../core/api.service';
import { catalogueDateLabel } from '../core/catalogue-time';

type ChatMessage =
  | { kind: 'question'; text: string }
  | { kind: 'answer'; text: string; events: AssistantEvent[]; criteria: AssistantTurn['criteria'] };

@Component({
  selector: 'app-assistant-chat',
  imports: [FormsModule, RouterLink],
  templateUrl: './assistant-chat.component.html',
  styleUrl: './assistant-chat.component.css'
})
export class AssistantChatComponent {
  private readonly api = inject(ApiService);
  private readonly destroy = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private readonly launcher = viewChild.required<ElementRef<HTMLButtonElement>>('launcher');
  private readonly input = viewChild<ElementRef<HTMLInputElement>>('input');
  private readonly transcript = viewChild<ElementRef<HTMLElement>>('transcript');
  private readonly detailHeading = viewChild<ElementRef<HTMLElement>>('detailHeading');
  private conversationId: string | null = null;

  readonly opened = signal(false);
  readonly messages = signal<ChatMessage[]>([]);
  readonly detail = signal<AssistantEvent | null>(null);
  readonly busy = signal(false);
  readonly formatDate = catalogueDateLabel;
  readonly availability: Record<AssistantEvent['availability'], string> = {
    AVAILABLE: 'Places disponibles',
    SOLD_OUT: 'Événement complet',
    UNAVAILABLE: 'Réservation indisponible'
  };
  query = '';

  toggle(): void {
    if (this.opened()) {
      this.close();
      return;
    }
    this.opened.set(true);
    afterNextRender(() => {
      this.input()?.nativeElement.focus();
      this.scrollToLatest();
    }, { injector: this.injector });
  }

  close(): void {
    this.opened.set(false);
    this.launcher().nativeElement.focus();
  }

  send(): void {
    const question = this.query.trim();
    if (!question || this.busy()) return;
    this.query = '';
    this.input()?.nativeElement.focus();
    this.search(question, question);
  }

  showRecent(): void {
    if (!this.busy()) this.search('', 'Voir les événements récents');
  }

  private search(query: string, question: string): void {
    this.busy.set(true);
    this.detail.set(null);
    this.messages.update(messages => [...messages, { kind: 'question', text: question }]);
    this.scrollAfterRender();
    this.api.assistantTurn(query, this.conversationId).pipe(
      takeUntilDestroyed(this.destroy),
      finalize(() => this.busy.set(false))
    ).subscribe({
      next: response => {
        this.conversationId = response.conversationId;
        this.addAnswer(response.message, response.events, response.criteria);
      },
      error: error => this.addAnswer(this.errorText(error))
    });
  }

  openEvent(id: number): void {
    if (this.busy()) return;
    this.busy.set(true);
    this.detail.set(null);
    this.api.assistantEvent(id).pipe(
      takeUntilDestroyed(this.destroy),
      finalize(() => this.busy.set(false))
    ).subscribe({
      next: event => {
        this.detail.set(event);
        afterNextRender(() => this.detailHeading()?.nativeElement.focus(), { injector: this.injector });
      },
      error: error => {
        if (error instanceof HttpErrorResponse && error.status === 404) {
          this.messages.update(messages => messages.map(message => message.kind === 'answer'
            ? { ...message, events: message.events.filter(event => event.id !== id) }
            : message));
          this.addAnswer('Cet événement public est introuvable.');
        } else {
          this.addAnswer(this.errorText(error));
        }
      }
    });
  }

  closeEvent(): void {
    this.detail.set(null);
    this.input()?.nativeElement.focus();
  }

  clear(): void {
    if (this.busy()) return;
    const id = this.conversationId;
    if (!id) { this.clearMessages(); return; }
    this.busy.set(true);
    this.api.clearAssistant(id).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.busy.set(false)))
      .subscribe({
        next: () => this.clearMessages(),
        error: () => this.addAnswer('L’effacement est momentanément indisponible. Réessayez dans un instant.')
      });
  }

  private clearMessages(): void {
    this.conversationId = null;
    this.messages.set([]);
    this.detail.set(null);
    this.query = '';
    this.input()?.nativeElement.focus();
  }

  private addAnswer(text: string, events: AssistantEvent[] = [], criteria: AssistantTurn['criteria'] = null): void {
    this.messages.update(messages => [...messages, { kind: 'answer', text, events, criteria }]);
    this.scrollAfterRender();
  }

  private scrollAfterRender(): void {
    afterNextRender(() => this.scrollToLatest(), { injector: this.injector });
  }

  private scrollToLatest(): void {
    const transcript = this.transcript()?.nativeElement;
    if (transcript) transcript.scrollTop = transcript.scrollHeight;
  }

  private errorText(error: unknown): string {
    return error instanceof HttpErrorResponse && error.status === 400
      ? 'Limitez la recherche à 250 caractères.'
      : 'Le catalogue est momentanément indisponible. Réessayez dans quelques instants.';
  }
}
